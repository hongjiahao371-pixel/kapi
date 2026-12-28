import { familyAuthor, FamilyProfile } from './Family';
import { checkTarget, familyTargets, FamilyTarget } from './FamilyMaintenance';
import { Ledger, LedgerRecord, moneyText, num, str } from './Ledger';
import { csvContent, localDate } from './Operations';
import { PanelSession, panelURL } from './NASPanel';

export interface OwnFamilyFile {
  count:number;
  unassigned:number;
  invalid:number;
  first:string;
  last:string;
  csv:string;
}

export function canInviteFromPanel(profile:FamilyProfile|undefined):boolean{
  return !!profile&&!profile.pendingPersonal&&profile.memberID==='owner'&&
    profile.rootURL.startsWith('https://')&&profile.personal.baseURL===profile.rootURL;
}

export function invitePanelURL(session:PanelSession):string{
  const p=session.profile;
  if(!p||!canInviteFromPanel(p))throw new Error('请从 NAS 的连接维护面板生成邀请');
  const url=panelURL(session,'');
  if(url!==p.rootURL+'/panel/')throw new Error('请核对 NAS 面板地址');
  return url;
}

// Deliberately do not dereference accounts, categories, orders or other members'
// transactions. A refund references only the row number inside this export.
export function ownFamilyFile(session:PanelSession,ledger:Ledger,book:string):OwnFamilyFile{
  const profile=session.profile;
  if(!profile||!session.activeID||!book||profile.pendingPersonal||!profile.memberID||
    !session.current.link||!session.current.link.token.trim()||!session.personal.link?.token.trim()||
    session.current.link.baseURL!==session.pairedAddress||session.shownAddress.trim()!==session.pairedAddress)
    throw new Error('请先核对家庭空间及当前连接');
  const targets=familyTargets(profile,session.personal.link);
  checkTarget(targets[0],session.personal.link,session.personal.origin,session.personal.member);
  const current=targets.find((t:FamilyTarget)=>t.id===session.activeID);
  if(!current||current.member!==session.current.member||session.current.origin!==ledger.state.origin||
    session.current.member!==ledger.familyMemberID||session.current.member!==profile.memberID)
    throw new Error('当前家庭身份不一致，请重新连接');
  checkTarget(current,session.current.link,ledger.state.origin,ledger.familyMemberID);
  const selected=ledger.find('ledger',book);
  if(!selected||selected.deleted)throw new Error('请先选择有效的家庭账本');
  const mine:LedgerRecord[]=[];
  let unassigned=0,invalid=0;
  const positions=new Map<string,number>();
  for(const row of ledger.transactions()){
    if(str(row,'ledger_id')!==book)continue;
    const author=familyAuthor(row);
    if(!author){unassigned++;continue;}
    if(author!==profile.memberID)continue;
    const at=num(row,'occurred_at'),amount=num(row,'amount_minor'),kind=str(row,'direction');
    if(!Number.isSafeInteger(at)||at<=0||!Number.isFinite(new Date(at).getTime())||
      !Number.isSafeInteger(amount)||amount<=0||!['INCOME','EXPENSE'].includes(kind)||
      (!!str(row,'to_account_id')&&kind!=='EXPENSE')|| (!!str(row,'refund_of_id')&&kind!=='INCOME')){
      invalid++;continue;
    }
    if(positions.has(row.entity_id))throw new Error('流水编号重复，请先核对账本');
    mine.push(row);positions.set(row.entity_id,mine.length);
  }
  const lines:string[][]=[['交易时间','收支','金额','商户','备注','退款原单（流水序号）']];
  for(const row of mine){
    const refund=str(row,'refund_of_id'),original=positions.get(refund);
    const kind=str(row,'to_account_id')?'转账':refund?'退款':str(row,'direction')==='INCOME'?'收入':'支出';
    lines.push([localDate(num(row,'occurred_at')),kind,moneyText(num(row,'amount_minor')),
      str(row,'merchant'),str(row,'note'),refund?(original?String(original):'原单未导出'):'']);
  }
  return {count:mine.length,unassigned:unassigned,invalid:invalid,
    first:mine.length?lines[mine.length][0].slice(0,10):'',last:mine.length?lines[1][0].slice(0,10):'',
    csv:mine.length?csvContent(lines):''};
}
