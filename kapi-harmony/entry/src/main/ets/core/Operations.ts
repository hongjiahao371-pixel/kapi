export {restoreRecord} from './Recycle';
import {parseImportHistory} from './ImportHistory';
import {familyEditable} from './Family';
import {Draft,Ledger,LedgerRecord,LedgerState,Scalar,str,num,moneyText,parseMoney,accountAvailable,validateRecord,compare,Stamp} from './Ledger';
export interface AccountDraft {id:string;name:string;kind:string;currency:string;balance:string;balanceAt:number;included:boolean;hidden:boolean;ledgerID:string;scopes:string[];}
export function saveAccount(l:Ledger,d:AccountDraft):void {
 const name=d.name.trim(),book=l.find('ledger',d.ledgerID);if(!d.id||!name||name.length>40||!['CASH','DEBIT','CREDIT','NETWORK','INVESTMENT','STORED','VIRTUAL','LOAN'].includes(d.kind)||!['CNY','USD','HKD','POINT'].includes(d.currency)||!book||book.deleted||!Array.isArray(d.scopes)||!d.scopes.every((id:string)=>{const row=l.find('ledger',id);return typeof id==='string'&&!!row&&!row.deleted;})||typeof d.included!=='boolean'||typeof d.hidden!=='boolean')throw new Error('请核对账户名称、类型、币种和账本范围');
 if(l.active('account').some((a:LedgerRecord)=>a.entity_id!==d.id&&str(a,'name')===name))throw new Error('已有同名账户');
 const prior=l.find('account',d.id),hasTransactions=l.transactions().some((t:LedgerRecord)=>str(t,'account_id')===d.id||str(t,'to_account_id')===d.id);
 const hasInvestments=['investment_trade','investment_dividend','investment_repo'].some(entity=>l.active(entity).some((row:LedgerRecord)=>{const p=JSON.parse(str(row,'payload')) as Record<string,Scalar>;return p['account_id']===d.id||p['accountId']===d.id;}));
 if(prior&&str(prior,'currency')!==d.currency&&(hasTransactions||hasInvestments))throw new Error('已有交易的账户不能直接更换币种，请新建对应币种账户');
 if(prior&&str(prior,'kind')==='INVESTMENT'&&d.kind!=='INVESTMENT'&&hasInvestments)throw new Error('账户还有投资记录，不能改为其他类型');
 let balance=0;if(d.balance.trim()){const raw=d.balance.trim();balance=/^[+-]?0(?:\.0{1,2})?$/.test(raw)?0:(raw.startsWith('-')?-1:1)*parseMoney(raw.replace(/^[+-]/,''));if(!Number.isSafeInteger(d.balanceAt)||d.balanceAt<=0||!Number.isFinite(new Date(d.balanceAt).getTime()))throw new Error('请核对余额校准时间');}
 const at=d.balance.trim()?d.balanceAt:null;
 const fields:Record<string,Scalar>={name:name,kind:d.kind,currency:d.currency,icon:d.kind,include_net_assets:d.included&&d.currency==='CNY'&&d.kind!=='VIRTUAL',hidden:d.hidden,ledger_scope_json:JSON.stringify(Array.from(new Set(d.scopes)))};
 if(!prior){fields['ledger_id']=d.ledgerID;fields['sort_order']=l.active('account').length;}
 const work=l.clone();work.edit('account',d.id,fields);
 // A calibration is one pair. Re-stamp both when either changes so concurrent devices cannot mix their values.
 if(!prior||prior.values['balance_minor']!==balance||prior.values['balance_as_of']!==at)work.edit('account',d.id,{balance_minor:balance,balance_as_of:at},false,true);
 l.state=work.state;
}
export function saveBook(l:Ledger,id:string,name:string):void {const n=name.trim();if(!id||!n||n.length>32)throw new Error('账本名称需要 1–32 个字');if(l.active('ledger').some((r:LedgerRecord)=>r.entity_id!==id&&l.name('ledger',r.entity_id)===n))throw new Error('已有同名账本');const old=l.find('ledger',id);const payload:Record<string,Scalar>=old?JSON.parse(str(old,'payload')) as Record<string,Scalar>:{id:id,createdAt:Date.now()};payload['name']=n;l.edit('ledger',id,{payload:JSON.stringify(payload)});}
export function archiveBook(l:Ledger,id:string):void {if(l.active('ledger').length<=1)throw new Error('至少保留一个账本');if(l.transactions().some((r:LedgerRecord)=>str(r,'ledger_id')===id))throw new Error('账本还有账单，请先处理或保留此账本');l.edit('ledger',id,{},true);}
export function deleteMonth(l:Ledger,book:string,month:string):number {
 if(!/^20\d\d-(0[1-9]|1[0-2])$/.test(month))throw new Error('请选择有效月份');
 const active=l.transactions();
 const rows=active.filter((r:LedgerRecord)=>str(r,'ledger_id')===book&&localDate(num(r,'occurred_at')).startsWith(month)&&familyEditable(l,r,l.familyMemberID));
 // A refund outside this exact deletion set would otherwise become standalone income.
 const selected=new Set<string>(rows.map((r:LedgerRecord)=>r.entity_id));
 if(active.some((r:LedgerRecord)=>!selected.has(r.entity_id)&&selected.has(str(r,'refund_of_id'))))
  throw new Error('本月原消费有关联退款不在删除范围内，请先在搜索流水中核对退款，未删除任何账单');
 const work=l.clone();
 rows.forEach((r:LedgerRecord)=>work.edit('txn',r.entity_id,{},true));
 l.state=work.state;
 return rows.length;
}
export function localDate(time:number):string {const d=new Date(time);if(!Number.isSafeInteger(time)||!Number.isFinite(d.getTime()))throw new Error('日期无效');return d.getFullYear()+'-'+String(d.getMonth()+1).padStart(2,'0')+'-'+String(d.getDate()).padStart(2,'0')+' '+String(d.getHours()).padStart(2,'0')+':'+String(d.getMinutes()).padStart(2,'0')+':'+String(d.getSeconds()).padStart(2,'0');}
function cell(v:string):string {const safe=/^[\s\u0000-\u001f]*[=+@-]|^[\u0000-\u001f]/.test(v)?"'"+v:v;return '"'+safe.replace(/"/g,'""')+'"';}
export function exportCSV(l:Ledger,book:string,selected?:string[]):string {
 const allowed=selected?new Set(selected):null;
 const records=l.transactions().filter((r:LedgerRecord)=>str(r,'ledger_id')===book&&(!allowed||allowed.has(r.entity_id)));
 // References are local to this file. Never leak raw ledger IDs or unselected transactions.
 const positions=new Map<string,number>();
 records.forEach((r:LedgerRecord,i:number)=>positions.set(r.entity_id,i+1));
 const rows=[['交易时间','收支','金额','商户','分类','账户','转入账户','备注','交易单号','不计预算','退款原单（流水序号）']];
 records.forEach((r:LedgerRecord)=>{
  const c=l.find('category',str(r,'category_id')),refund=l.isRefund(r),original=positions.get(str(r,'refund_of_id'));
  const kind=str(r,'to_account_id')?'转账':refund?'退款':str(r,'direction')==='INCOME'?'收入':'支出';
  rows.push([localDate(num(r,'occurred_at')),kind,moneyText(num(r,'amount_minor')),str(r,'merchant'),c&&str(c,'ledger_id')===book?l.categoryPath(c):'',
   l.name('account',str(r,'account_id')),l.name('account',str(r,'to_account_id')),str(r,'note'),str(r,'shortcut_external_key'),
   r.values['exclude_from_budget']===true?'是':'否',refund?(original?String(original):'原单未导出'):'']);
 });
 return csvContent(rows);
}
export function csvContent(rows:string[][]):string {
 return '\uFEFF'+rows.map((row:string[])=>row.map(cell).join(',')).join('\r\n');
}
export interface Backup {space?:string;format:string;version:number;createdAt:number;rows:LedgerRecord[];localHistory?:string;}
export function backup(l:Ledger):string {const doc:Backup={space:l.familyMemberID?'family':'personal',format:'guizhang-harmony-ledger',version:1,createdAt:Date.now(),rows:l.state.rows,localHistory:l.state.local_history};return JSON.stringify(doc);}
export function restoreBackup(l:Ledger,text:string):number {
 if(text.length>30*1024*1024)throw new Error('备份文件过大');const b=JSON.parse(text) as Backup;
 if(!b||b.format!=='guizhang-harmony-ledger'||b.version!==1||!Array.isArray(b.rows)||b.rows.length>100000)throw new Error('不是有效的归账备份');
 if(l.familyMemberID||b.space==='family'||(b.space!==undefined&&b.space!=='personal'))throw new Error('家庭备份与个人账本分开保存，请勿跨空间合并');
 b.rows.forEach(validateRecord);
 if(b.rows.some((r:LedgerRecord)=>r.entity==='txn'&&!!str(r,'family_created_by')))throw new Error('备份中含家庭成员记录，不能合入个人账本');
 const keys=b.rows.map((r:LedgerRecord)=>JSON.stringify([r.entity,r.entity_id]));if(new Set(keys).size!==keys.length)throw new Error('备份包含重复身份');
 const work=l.clone();work.ingest(b.rows,work.state.cursor);
 for(const r of b.rows){
  const old=l.find(r.entity,r.entity_id),merged=work.find(r.entity,r.entity_id)!;const deleted=merged.deleted;const fields:Record<string,Scalar>={};
  Object.keys(r.values).forEach((key:string)=>{const incoming=r.fv[key]||{l:r.lamport,d:''},before:Stamp=old?.fv[key]||{l:0,d:''};if(!old||compare(incoming,before)>0)fields[key]=merged.values[key];});
  if(Object.keys(fields).length)work.edit(r.entity,r.entity_id,fields,false,true);
  if(deleted&&(!old||Object.keys(fields).length||compare(r.del_fv,old.del_fv)>0))work.edit(r.entity,r.entity_id,{},true);
 }
 if(b.localHistory){if(typeof b.localHistory!=='string'||b.localHistory.length>20*1024*1024)throw new Error('备份导入历史无效');const incoming=parseImportHistory(b.localHistory),existing=parseImportHistory(work.state.local_history||'[]');const merged=JSON.stringify(existing.concat(incoming.filter(v=>!existing.some(e=>e.id===v.id))));parseImportHistory(merged);work.state.local_history=merged;}
 work.assertNoRemoteDuplicates();l.state=work.state;return b.rows.length;
}
export interface Recurring {id:string;title:string;amountMinor:number;nextDate:string;frequency:string;enabled:boolean;lastNotifiedDate:string|null;anchorDay:number;}
export function recurring(l:Ledger):Recurring[]{return l.active('recurring').map((r:LedgerRecord)=>JSON.parse(str(r,'payload')) as Recurring).sort((a:Recurring,b:Recurring)=>a.nextDate.localeCompare(b.nextDate));}
export function matchesReminder(row:LedgerRecord|undefined,r:Recurring):boolean {
 if(!row||row.deleted||row.entity_id!==r.id)return false;
 const stored=JSON.parse(str(row,'payload')) as Recurring;
 return stored.id===r.id&&stored.title===r.title&&stored.amountMinor===r.amountMinor&&stored.nextDate===r.nextDate&&
  stored.frequency===r.frequency&&stored.enabled===r.enabled&&stored.anchorDay===r.anchorDay&&stored.lastNotifiedDate===r.lastNotifiedDate;
}
export function removeRecurring(l:Ledger,r:Recurring):void {
 if(l.familyMemberID)throw new Error('家庭共享空间不支持移除个人周期计划');
 const row=l.find('recurring',r.id);
 if(!matchesReminder(row,r))throw new Error('计划已发生变化，请重新核对');
 l.edit('recurring',r.id,{},true);
}
export function saveRecurring(l:Ledger,r:Recurring):void {if(l.find('recurring',r.id)?.deleted)throw new Error('计划已移除，请重新核对');const d=new Date(r.nextDate+'T12:00:00');if(!r.title.trim()||r.title.length>80||!/^20\d{2}-\d{2}-\d{2}$/.test(r.nextDate)||localDate(d.getTime()).slice(0,10)!==r.nextDate||!['MONTHLY','YEARLY','ONCE'].includes(r.frequency)||!Number.isSafeInteger(r.amountMinor)||r.amountMinor<=0)throw new Error('请核对提醒名称、金额和日期');l.edit('recurring',r.id,{payload:JSON.stringify(r)});}
// Same schedule as Android ReminderSchedule.next. Catch up missed periods in
// one write, preserving the original day when February or a short month clamps it.
export function advanceRecurring(l:Ledger,r:Recurring,now:number=Date.now()):void {
 const row=l.find('recurring',r.id);
 if(!r.enabled||!matchesReminder(row,r))
  throw new Error('计划已发生变化，请重新核对');
 const next=JSON.parse(JSON.stringify(r)) as Recurring;
 next.lastNotifiedDate=null;
 if(r.frequency==='ONCE')next.enabled=false;
 else{
  const d=new Date(r.nextDate+'T12:00:00'),today=localDate(now).slice(0,10);
  const day=r.anchorDay||d.getDate();
  if(!['MONTHLY','YEARLY'].includes(r.frequency)||!Number.isInteger(day)||day<1||day>31||localDate(d.getTime()).slice(0,10)!==r.nextDate)
   throw new Error('请核对提醒频率和日期');
  const step=r.frequency==='MONTHLY'?1:12;
  do{
   d.setDate(1);d.setMonth(d.getMonth()+step);
   if(d.getFullYear()>2099)throw new Error('下一期超出支持的日期范围');
   d.setDate(Math.min(day,new Date(d.getFullYear(),d.getMonth()+1,0).getDate()));
   next.nextDate=localDate(d.getTime()).slice(0,10);
  }while(next.nextDate<=today);
 }
 saveRecurring(l,next);
}

export interface ReviewedBill {imageDigest?:string;draft:Draft;automatic:boolean;categoryUserChosen:boolean;excludeBudget:boolean;tags:string[];}
/** Only an explicit category choice becomes a learning sample. Auto-confirmation does not train itself. */
export function saveReviewedBill(l:Ledger,review:ReviewedBill):void {
 writeReview(l,review,false);
}
// One in-memory authorization for a manual copy. Never give the original
// wallet key, screenshot alias, capture evidence or refund link to a new bill.
export interface RepeatSelection {originalID:string;version:string;book:string;newID:string;}
export function prepareRepeat(l:Ledger,book:string,row:LedgerRecord,newID:string):RepeatSelection{
 const current=l.find('txn',row.entity_id);
 if(!current||current.deleted||str(current,'ledger_id')!==book||JSON.stringify(current)!==JSON.stringify(row)||
   !familyEditable(l,current,l.familyMemberID)||!newID.trim()||l.find('txn',newID)||
   !['INCOME','EXPENSE'].includes(str(current,'direction'))||str(current,'to_account_id')||str(current,'refund_of_id'))
   throw new Error('原账单已变化或无法复制，请重新核对');
 return {originalID:current.entity_id,version:JSON.stringify(current),book:book,newID:newID};
}
export function saveConfirmedRepeat(l:Ledger,review:ReviewedBill,selected:RepeatSelection,confirmed:boolean):void {
 const d=review.draft,original=l.find('txn',selected.originalID);
 if(confirmed!==true||!original||selected.newID!==d.id||selected.book!==d.ledgerID||review.imageDigest||
    d.evidenceKey||d.externalKey||prepareRepeat(l,d.ledgerID,original,d.id).version!==selected.version)
    throw new Error('请重新核对并确认再记一笔');
 // Only the exact prefilled payment may pass the soft duplicate warning.
 // If a user changes it to another existing transaction, normal checks still apply.
 const same=str(original,'direction')===d.direction&&str(original,'merchant')===d.merchant&&
   num(original,'amount_minor')===parseMoney(d.amount)&&num(original,'occurred_at')===d.occurredAt;
 writeReview(l,review,same);
}
function writeReview(l:Ledger,review:ReviewedBill,allowSimilar:boolean):void {
 const d=review.draft,prior=l.find('txn',d.id);const source=review.categoryUserChosen?'MANUAL':prior?str(prior,'source'):review.automatic?'LOCAL_FALLBACK':'MANUAL';
 const work=l.clone();
 if(review.imageDigest&&(prior||work.recordedPicture(review.imageDigest)))throw new Error('这张截图已经记录，未重复入账');
 work.save(d,allowSimilar);
 if(review.imageDigest)work.rememberPicture(review.imageDigest,d.id);
 work.edit('txn',d.id,{source:source,exclude_from_budget:review.excludeBudget,tags_json:JSON.stringify(review.tags.map((t:string)=>t.trim()).filter((t:string)=>!!t).slice(0,20))});l.state=work.state;
}

export function editCategory(l:Ledger,id:string,name:string,icon:string):void {
 const row=l.find('category',id),n=name.trim();if(!row||row.deleted||!n||n.length>32||icon.length>60)throw new Error('请核对分类名称与图标');
 if(l.active('category').some((r:LedgerRecord)=>r.entity_id!==id&&str(r,'ledger_id')===str(row,'ledger_id')&&str(r,'kind')===str(row,'kind')&&str(r,'parent_id')===str(row,'parent_id')&&str(r,'name')===n))throw new Error('同一级已有这个分类');
 l.edit('category',id,{name:n,icon:icon});
}
export function archiveCategory(l:Ledger,id:string):void {
 const row=l.find('category',id);if(!row||row.deleted)throw new Error('分类不存在');
 if(l.active('category').some((r:LedgerRecord)=>str(r,'parent_id')===id))throw new Error('请先处理这个大分类下的小分类');
 if(l.active('budget').some((r:LedgerRecord)=>{const p=JSON.parse(str(r,'payload')) as Record<string,Scalar>;return p['categoryId']===id;}))throw new Error('预算正在使用这个分类，请先调整预算');
 if(l.state.rows.some((r:LedgerRecord)=>r.entity==='txn'&&str(r,'category_id')===id)||l.active('category_rule').some((r:LedgerRecord)=>{const p=JSON.parse(str(r,'payload')) as Record<string,Scalar>;return p['categoryId']===id;}))throw new Error('已有账单或规则使用该分类，请保留它或先调整对应记录');
 l.edit('category',id,{},true);
}
