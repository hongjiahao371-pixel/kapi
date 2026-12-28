import { Ledger, LedgerRecord, str, num, parseMoney, paymentComparisonKey, receiptMerchantIdentity } from './Ledger';
import { familyAuthor, familyEditable } from './Family';

export const REVIEW_MODES:string[]=['全部','支出','收入','退款','划转','未分类','疑似重复'];
export interface ReviewFilter {
  book:string; query:string; from:string; to:string; mode:string;
  accountID?:string; categoryID?:string; tag?:string;
}
interface FilterChoice {id:string; label:string;}
interface ReviewMember {row:LedgerRecord; origin:string;}
interface ReviewGroup {reason:string; members:ReviewMember[];}
export interface ReviewResult {
  rows:LedgerRecord[]; error:string;
  peers:Map<string,LedgerRecord>; groups:Map<string,ReviewGroup>;
  accounts:FilterChoice[]; categories:FilterChoice[]; tags:string[]; rowTags:Map<string,string[]>;
}
function midnight(day:string):number {
  if(!/^\d{4}-\d\d-\d\d$/.test(day))return NaN;
  const p=day.split('-').map(Number);
  const d=new Date(p[0],p[1]-1,p[2]);
  return d.getFullYear()===p[0]&&d.getMonth()===p[1]-1&&d.getDate()===p[2]?d.getTime():NaN;
}
function tagsOf(row:LedgerRecord):string[] {
  const raw=str(row,'tags_json');
  if(!raw||raw==='[]')return [];
  try {
    const tags=JSON.parse(raw) as string[];
    if(!Array.isArray(tags))return [];
    const values=new Set<string>();
    for(const tag of tags)if(typeof tag==='string'&&tag.trim())values.add(tag.trim());
    return Array.from(values);
  }catch{return [];}
}
interface TimeEvidence {source?:string; precision?:string; selectedAt?:number; malformed?:boolean;}
function reviewGroupIndex(l:Ledger,rows:LedgerRecord[],result:ReviewResult):void {
  // Use shared group references so an n-way collision takes linear space, not n copies per row.
  const index=new Map<string,ReviewGroup>();
  const sources:Record<string,string>={MANUAL:'手动记录',SYNC:'同步记录',LOCAL_FALLBACK:'本机识别',
    BILL_WECHAT:'微信导入',BILL_ALIPAY:'支付宝导入',BILL_BANK_TABLE:'银行导入',BILL_GENERIC:'账单导入'};
  for(const row of rows){
    const at=num(row,'occurred_at'),amount=num(row,'amount_minor'),direction=str(row,'direction');
    if(str(row,'refund_of_id')||str(row,'to_account_id')||!['INCOME','EXPENSE'].includes(direction)||
      !Number.isSafeInteger(at)||!Number.isSafeInteger(amount)||at<=0||amount<=0)continue;
    const member=familyAuthor(row).trim();
    if(l.familyMemberID&&!member)continue;
    const order=paymentComparisonKey(str(row,'shortcut_external_key'));
    const rawTime=str(row,'time_evidence_json');
    let time:TimeEvidence={};
    if(rawTime){
      try{time=(JSON.parse(rawTime) as TimeEvidence)||{malformed:true};}
      catch{time={malformed:true};}
    }
    const validTime=typeof time==='object'&&!Array.isArray(time)&&!time.malformed&&
      (time.selectedAt===undefined||time.selectedAt===at);
    let match:string[];
    let reason:string;
    if(order&&!/^(SCREEN_CAPTURE|SCREENSHOT):/.test(order)){
      if(order.endsWith(':'))continue;
      match=['order',order];
      reason=order.startsWith('IMPORT_FILE:')?'同一导入文件及行号':'相同交易标识';
    }else{
      // A capture fingerprint alone does not identify an order. A rounded date/minute
      // is also insufficient evidence for a same-second match.
      const account=str(row,'account_id').trim();
      const rawName=str(row,'merchant').trim().toLowerCase();
      const name=order?receiptMerchantIdentity(rawName):rawName;
      if(!name||!account||!validTime||(rawTime&&time.precision!=='SECOND'))continue;
      match=['detail',account,name,String(amount),String(Math.floor(at/1000))];
      reason='同账户、同秒、同金额、同商户';
    }
    const key=JSON.stringify([member,direction].concat(match));
    let group=index.get(key);
    if(!group){group={reason:reason,members:[]};index.set(key,group);}
    const source=str(row,'source');
    let origin=typeof sources[source]==='string'?sources[source]:'导入或识别';
    if(validTime&&time.source==='USER')origin+=' · 用户确认时间';
    if(validTime&&time.source==='CREATION')origin+=' · 订单创建时间';
    group.members.push({row:row,origin:origin});
    if(group.members.length>1){
      const first=group.members[0].row;
      if(group.members.length===2){
        result.groups.set(first.entity_id,group);
        result.peers.set(first.entity_id,row);
      }
      result.groups.set(row.entity_id,group);
      result.peers.set(row.entity_id,first);
    }
  }
}
export function billReview(l:Ledger,f:ReviewFilter):ReviewResult {
  const result:ReviewResult={rows:[],error:'',peers:new Map<string,LedgerRecord>(),groups:new Map<string,ReviewGroup>(),
    accounts:[{id:'',label:'全部账户'}],categories:[{id:'',label:'全部分类'}],tags:[''],rowTags:new Map<string,string[]>()};
  if(!f.book||!REVIEW_MODES.includes(f.mode))return result;
  const rows=l.transactions().filter((r:LedgerRecord)=>str(r,'ledger_id')===f.book);
  const accounts=new Map<string,string>(),categories=new Map<string,string>(),parents=new Map<string,string>();
  const kinds=new Map<string,string>();
  for(const item of l.state.rows){
    if(item.entity==='account')accounts.set(item.entity_id,str(item,'name'));
    if(item.entity!=='category'||item.deleted||str(item,'ledger_id')!==f.book)continue;
    categories.set(item.entity_id,l.categoryPath(item));
    parents.set(item.entity_id,str(item,'parent_id'));
    kinds.set(item.entity_id,str(item,'kind'));
  }
  // Keep the choices stable while filtering, even if a date is only partly entered.
  // Only expose facets that are used by transactions in the selected book.
  const accountIDs=new Set<string>(),categoryIDs=new Set<string>(),tagNames=new Set<string>();
  for(const row of rows){
    const tags=tagsOf(row);
    if(tags.length)result.rowTags.set(row.entity_id,tags);
    for(const tag of tags)tagNames.add(tag);
    accountIDs.add(str(row,'account_id'));accountIDs.add(str(row,'to_account_id'));
    const id=str(row,'category_id');
    categoryIDs.add(id);categoryIDs.add(parents.get(id)||'');
  }
  const choices:FilterChoice[]=[];
  accountIDs.forEach((id:string)=>{
    if(id)choices.push({id:id,label:accounts.get(id)||'历史账户 · '+id.slice(-6)});
  });
  result.accounts=result.accounts.concat(choices);
  const paths:FilterChoice[]=[];
  categoryIDs.forEach((id:string)=>{
    const name=categories.get(id);
    if(name)paths.push({id:id,label:(kinds.get(id)==='INCOME'?'收入':'支出')+' · '+name});
  });
  paths.sort((a:FilterChoice,b:FilterChoice)=>a.label.localeCompare(b.label));
  result.categories=result.categories.concat(paths);
  result.tags=result.tags.concat(Array.from(tagNames));
  const from=f.from.trim(),to=f.to.trim();
  if((from&&!Number.isFinite(midnight(from)))||(to&&!Number.isFinite(midnight(to))))result.error='请输入有效日期 YYYY-MM-DD';
  else if(from&&to&&from>to)result.error='结束日期不能早于开始日期';
  if(result.error)return result;
  const lo=from?midnight(from):0;
  const end=new Date(to?midnight(to):0);
  const hi=to?end.setDate(end.getDate()+1):Number.MAX_SAFE_INTEGER;
  const q=f.query.trim().toLowerCase();
  // Build matches before filtering. A peer outside the period or search is still
  // evidence, but never enters the selectable result set as a side effect.
  if(f.mode==='疑似重复')reviewGroupIndex(l,rows,result);
  result.rows=rows.filter((r:LedgerRecord)=>{
    const at=num(r,'occurred_at');if(at<lo||at>=hi)return false;
    const id=str(r,'category_id'),category=categories.get(id)||'';
    const origin=str(r,'account_id'),destination=str(r,'to_account_id');
    const transfer=!!destination,refund=!!str(r,'refund_of_id'),direction=str(r,'direction');
    if(f.mode==='疑似重复'&&!result.groups.has(r.entity_id))return false;
    if(f.mode==='收入'&&(transfer||refund||direction!=='INCOME'))return false;
    if(f.mode==='支出'&&(transfer||direction!=='EXPENSE'))return false;
    if(f.mode==='划转'&&!transfer||f.mode==='退款'&&!refund||f.mode==='未分类'&&(transfer||!!category))return false;
    if(f.accountID&&f.accountID!==origin&&f.accountID!==destination)return false;
    if(f.categoryID&&(!categories.has(f.categoryID)||(id!==f.categoryID&&parents.get(id)!==f.categoryID)))return false;
    const tags=result.rowTags.get(r.entity_id)||[];
    if(f.tag&&!tags.includes(f.tag))return false;
    return !q||[str(r,'merchant'),str(r,'note'),category,accounts.get(origin)||'',accounts.get(destination)||'',
      tags.map((tag:string)=>'#'+tag).join(' ')].join(' ').toLowerCase().includes(q);
  });
  return result;
}
export function refundable(l:Ledger,row:LedgerRecord,exclude:string=''):number {
  if(row.deleted||str(row,'direction')!=='EXPENSE'||str(row,'to_account_id')||str(row,'refund_of_id'))return 0;
  let left=num(row,'amount_minor');
  for(const r of l.state.rows){
    if(r.entity!=='txn'||r.deleted||str(r,'refund_of_id')!==row.entity_id||r.entity_id===exclude)continue;
    if(!l.isRefund(r)||num(r,'amount_minor')<=0)return 0;
    left-=num(r,'amount_minor');
  }
  return Number.isSafeInteger(left)&&left>0?left:0;
}
export function refundCandidates(l:Ledger,book:string,refundID:string,query:string):LedgerRecord[]{
  const r=l.find('txn',refundID);
  if(!r||r.deleted||str(r,'ledger_id')!==book||str(r,'direction')!=='INCOME'||str(r,'refund_of_id')||str(r,'to_account_id')||!familyEditable(l,r,l.familyMemberID))return [];
  const costs=l.transactions().filter((x:LedgerRecord)=>str(x,'ledger_id')===book&&str(x,'direction')==='EXPENSE'&&!str(x,'to_account_id')&&
    num(x,'occurred_at')<=num(r,'occurred_at')&&familyEditable(l,x,l.familyMemberID)&&
    (str(x,'merchant')+' '+str(x,'note')+' '+l.name('account',str(x,'account_id'))).toLowerCase().includes(query.trim().toLowerCase()));
  const used=new Map<string,number>();
  l.transactions().forEach((x:LedgerRecord)=>{const id=str(x,'refund_of_id');if(id)used.set(id,(used.get(id)||0)+num(x,'amount_minor'));});
  return costs.filter((x:LedgerRecord)=>num(x,'amount_minor')-(used.get(x.entity_id)||0)>=num(r,'amount_minor'));
}
function refundableOriginal(l:Ledger,book:string,id:string):LedgerRecord{
  const row=l.find('txn',id);
  if(!row||row.deleted||!book||str(row,'ledger_id')!==book||!familyEditable(l,row,l.familyMemberID)||str(row,'direction')!=='EXPENSE'||str(row,'to_account_id'))throw new Error('请选择本账本中本人记录的消费');
  return row;
}
export function linkRefund(l:Ledger,book:string,id:string,originalID:string):void{
  const r=l.find('txn',id);
  if(!r||r.deleted||str(r,'direction')!=='INCOME'||str(r,'to_account_id')||str(r,'ledger_id')!==book||!familyEditable(l,r,l.familyMemberID))throw new Error('请选择本人记录的收入');
  const existing=str(r,'refund_of_id');
  if(existing===originalID)return;
  if(originalID){
    const original=refundableOriginal(l,book,originalID);
    if(existing||num(r,'occurred_at')<num(original,'occurred_at')||num(r,'amount_minor')<=0||num(r,'amount_minor')>refundable(l,original))throw new Error('请核对退款金额、时间及已有的关联');
  }
  l.edit('txn',id,{refund_of_id:originalID||null});
}
export function newRefund(l:Ledger,book:string,originalID:string,id:string,amount:string,account:string,at:number):void{
  const original=refundableOriginal(l,book,originalID);
  if(!id||l.find('txn',id)||parseMoney(amount)>refundable(l,original)||at<num(original,'occurred_at'))throw new Error('请核对退款时间及可退金额');
  const work=l.clone();
  work.save({ledgerID:book,id:id,amount:amount,merchant:str(original,'merchant')||'退款',note:'消费退款',occurredAt:at,accountID:account,categoryID:'',direction:'INCOME',externalKey:''});
  linkRefund(work,book,id,originalID);l.state=work.state;
}
