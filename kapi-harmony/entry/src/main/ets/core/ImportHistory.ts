import { Ledger, LedgerRecord, str, num } from './Ledger';
import { ImportPreviewRow, ImportCommitResult, commitImport } from './SmartImport';
import { importHash } from './ImportHash';
import { familyEditable } from './Family';
export interface ImportHistoryEntry {txnId:string;action:string;proof:string;}
export interface ImportBatch {id:string;ledgerId:string;createdAt:number;source:string;sourceRows:number;selected:number;added:number;skipped:number;skipCounts?:number[];incomeMinor:number;expenseMinor:number;refundMinor?:number;entries:ImportHistoryEntry[];undoneAt:number|null;undoSummary:UndoSummary|null;}
export interface UndoSummary {removed:number;modified:number;absent:number;linked:number;restricted:number;}
export interface UndoPreview {batch:ImportBatch;eligible:string[];summary:UndoSummary;}
// Stable positions in history backups. Never persist file names, row text or error messages.
const skipLabels:string[]=['确认重复','疑似重复','已忽略','未勾选','交易未完成或关闭','收支性质','时间','金额','账户','币种','交易号冲突','其他错误'];
function skipIndex(item:ImportPreviewRow):number {
 if(item.row.ignored)return 2;
 if(item.restoreRow&&!item.selected)return 3;
 const errors=item.errors.join(' ');
 // A selected row skipped during commit has matched an existing exact key.
 if(item.selected||item.exactDuplicate||errors.includes('文件内重复交易号'))return 0;
 if(errors.includes('同一交易号'))return 10;
 if(/未完成|已关闭/.test(errors))return 4;
 if(/中性流水|交易性质|债权|收支不明确/.test(errors))return 5;
 if(/币种|原币|折合/.test(errors))return 9;
 if(/账户|划转/.test(errors))return 8;
 if(/时间|日期/.test(errors))return 6;
 if(/金额|正数|小数/.test(errors))return 7;
 if(item.errors.length)return 11;
 return item.duplicateID?1:3;
}
function countSkipped(preview:ImportPreviewRow[],written:number[]):number[]{
 const done=new Set<number>(written),counts=skipLabels.map(()=>0);
 preview.forEach(item=>{if(!item.selected||!done.has(item.row.index))counts[skipIndex(item)]++;});
 return counts;
}
export function importSkipText(b:ImportBatch):string{
 const counts=b.skipCounts;
 if(!b.skipped)return '全部导入，无跳过记录';
 if(!counts)return '跳过 '+b.skipped+' 行，旧批次未记录原因';
 const errors=counts.slice(4).reduce((a,v)=>a+v,0);
 return '跳过 '+b.skipped+' 行，含错误 '+errors+' 行（每行只计主要原因）\n'+skipLabels.map((label,i)=>counts[i]?label+' '+counts[i]:'').filter(v=>!!v).join(' · ');
}
export function batchAddedText(b:ImportBatch):string{
 const restored=b.entries.filter(e=>e.action==='RESTORED').length;
 return '新增 '+(b.added-restored)+' 笔 · 恢复 '+restored+' 笔';
}
export function undoDetails(p:UndoPreview):string{
 const s=p.summary,b=p.batch;
 return batchAddedText(b)+'\n'+importSkipText(b)+'\n\n'+(b.undoneAt?'已撤销 ':'可撤销 ')+s.removed+' 笔，已删除或缺失 '+s.absent+' 笔\n保留已修改 '+s.modified+' 笔、退款关联 '+s.linked+' 笔、无权限 '+s.restricted+' 笔。';
}
export function rowProof(row:LedgerRecord):string {const keys=Object.keys(row.values).filter(k=>!k.startsWith('family_')).sort();return importHash(JSON.stringify([keys.map(k=>[k,row.values[k],row.fv[k]?.l||0,row.fv[k]?.d||'']),row.del_fv,row.deleted]));}
export function parseImportHistory(raw:string):ImportBatch[]{
 if(raw.length>20*1024*1024)throw new Error('导入历史过大，请先导出备份');const rows=JSON.parse(raw) as ImportBatch[];
 if(!Array.isArray(rows)||rows.length>10000)throw new Error('导入历史损坏，原数据保留');
 rows.forEach(r=>{
  if(!r||typeof r.id!=='string'||!r.id||r.id.length>200||typeof r.ledgerId!=='string'||!r.ledgerId||typeof r.source!=='string'||r.source.length>160||!Number.isSafeInteger(r.createdAt)||r.createdAt<=0||!Array.isArray(r.entries)||r.entries.length>100000)throw new Error('导入历史格式无效');
  if([r.sourceRows,r.selected,r.added,r.skipped,r.incomeMinor,r.expenseMinor].some(v=>!Number.isSafeInteger(v)||v<0)||r.added!==r.entries.length||r.selected>r.sourceRows||r.added>r.selected||new Set(r.entries.map(e=>e.txnId)).size!==r.entries.length)throw new Error('导入历史数量无效');
  if(r.refundMinor!==undefined&&(!Number.isSafeInteger(r.refundMinor)||r.refundMinor<0))throw new Error('导入历史退款金额无效');
  const c=r.skipCounts;
  if(c!==undefined&&(!Array.isArray(c)||c.length!==skipLabels.length||c.some(v=>!Number.isSafeInteger(v)||v<0)||c.reduce((a,v)=>a+v,0)!==r.skipped||r.sourceRows!==r.added+r.skipped))throw new Error('导入跳过原因统计无效');
  if(r.entries.some(e=>!e||typeof e.txnId!=='string'||!e.txnId||!['ADDED','RESTORED'].includes(e.action)||typeof e.proof!=='string'||!/^[a-f0-9]{64}$/.test(e.proof)))throw new Error('导入历史记录无效');
  if((r.undoneAt==null)!==(r.undoSummary==null)||r.undoneAt!=null&&(!Number.isSafeInteger(r.undoneAt)||r.undoneAt<r.createdAt))throw new Error('导入撤销状态无效');
  if(r.undoSummary&&[r.undoSummary.removed,r.undoSummary.modified,r.undoSummary.absent,r.undoSummary.linked,r.undoSummary.restricted].some(v=>!Number.isSafeInteger(v)||v<0))throw new Error('导入撤销数量无效');
 });
 if(new Set(rows.map(r=>r.id)).size!==rows.length)throw new Error('导入历史身份重复');return rows;
}
export function importHistory(l:Ledger,book:string=''):ImportBatch[]{return parseImportHistory(l.state.local_history||'[]').filter(r=>!book||r.ledgerId===book).sort((a,b)=>b.createdAt-a.createdAt||a.id.localeCompare(b.id));}
function writeBatch(l:Ledger,b:ImportBatch):void {const rows=importHistory(l).filter(r=>r.id!==b.id).concat([b]);const raw=JSON.stringify(rows);parseImportHistory(raw);l.state.local_history=raw;}
export function commitImportWithHistory(l:Ledger,preview:ImportPreviewRow[],book:string,id:string,source:string,makeID:()=>string,now:number=Date.now(),preserveCategories:boolean=false):ImportCommitResult {
 if(!id||!Number.isSafeInteger(now)||now<=0)throw new Error('导入批次身份无效');const known=importHistory(l).find(b=>b.id===id);if(known)return {added:0,skipped:preview.length,writtenIndices:[],expense:0,income:0};const work=l.clone(),before=new Map(work.state.rows.filter(r=>r.entity==='txn').map(r=>[r.entity_id,r]));const saved=commitImport(work,preview,book,makeID,preserveCategories);const entries:ImportHistoryEntry[]=work.transactions().filter(r=>!before.has(r.entity_id)||before.get(r.entity_id)!.deleted).map(r=>({txnId:r.entity_id,action:before.has(r.entity_id)?'RESTORED':'ADDED',proof:rowProof(r)}));
 // Keep gross spend non-negative for older readers of the backup format.
 const refunds=entries.reduce((sum:number,e:ImportHistoryEntry)=>{
  const r=work.find('txn',e.txnId);
  return r&&work.isRefund(r)?sum+num(r,'amount_minor'):sum;
 },0);
 if(saved.added||preview.some(item=>item.selected)){const batch:ImportBatch={id:id,ledgerId:book,createdAt:now,source:['支付宝','微信','归账流水 JSON','银行明细','通用账单','CSV','账单文件'].includes(source)?source:'账单文件',sourceRows:preview.length,selected:preview.filter(i=>i.selected).length,added:saved.added,skipped:saved.skipped,skipCounts:countSkipped(preview,saved.writtenIndices),incomeMinor:saved.income,expenseMinor:saved.expense+refunds,refundMinor:refunds,entries:entries,undoneAt:null,undoSummary:null};writeBatch(work,batch);}l.state=work.state;return saved;
}
export function previewImportUndo(l:Ledger,id:string,book:string):UndoPreview {
 const batch=importHistory(l,book).find(b=>b.id===id);if(!batch)throw new Error('导入批次不存在或账本已切换');if(batch.undoneAt)return {batch:batch,eligible:[],summary:batch.undoSummary!};const summary:UndoSummary={removed:0,modified:0,absent:0,linked:0,restricted:0},eligible:string[]=[];
 batch.entries.forEach(e=>{const r=l.find('txn',e.txnId);if(!r||r.deleted)summary.absent++;else if(!familyEditable(l,r,l.familyMemberID))summary.restricted++;else if(str(r,'ledger_id')!==book||rowProof(r)!==e.proof)summary.modified++;else eligible.push(r.entity_id);});
 let changed=true;while(changed){changed=false;const protectedIds=l.transactions().filter(r=>!eligible.includes(r.entity_id)).map(r=>str(r,'refund_of_id'));for(let i=eligible.length-1;i>=0;i--)if(protectedIds.includes(eligible[i])){eligible.splice(i,1);summary.linked++;changed=true;}}
 summary.removed=eligible.length;return {batch:batch,eligible:eligible,summary:summary};
}
export function undoImport(l:Ledger,id:string,book:string,now:number=Date.now()):UndoSummary {if(!Number.isSafeInteger(now)||now<=0)throw new Error('撤销时间无效');const work=l.clone(),checked=previewImportUndo(work,id,book);if(checked.batch.undoneAt)return checked.summary;checked.eligible.forEach(tx=>work.edit('txn',tx,{},true));writeBatch(work,{...checked.batch,undoneAt:now,undoSummary:checked.summary});l.state=work.state;return checked.summary;}
