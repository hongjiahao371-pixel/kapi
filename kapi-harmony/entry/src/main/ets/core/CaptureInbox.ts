import { Receipt, CaptureIdentity } from './Receipt';
import { captureReceiptIssue, storedCaptureIssue, receiptEvidenceText } from './QuickCapture';
import { paymentComparisonKey, distinctWalletPayments, sameCaptureEvidence, Ledger, LedgerRecord, str, parseMoney } from './Ledger';

// Schema 1 queues predate book selection. Missing or empty IDs stay unassigned:
// opening another book must never silently adopt a legacy draft.
export interface CaptureItem {id:string;createdAt:number;receipt:Receipt;ledgerID?:string;}
export interface CaptureInboxState {schema:number;items:CaptureItem[];}
export function emptyCaptureInbox():CaptureInboxState{return {schema:1,items:[]};}
function validateReceipt(r:Receipt,restoring:boolean=false):void {
  if(!r||typeof r.raw!=='string'||r.raw.length>12000||typeof r.amount!=='string'||
    typeof r.merchant!=='string'||!r.merchant.trim()||typeof r.externalKey!=='string'||r.externalKey.length>160||!Array.isArray(r.warnings)||
    !['EXPENSE','INCOME'].includes(r.direction)||parseMoney(r.amount)<=0||
    (r.evidenceKey!==undefined&&!/^[0-9a-f]{64}$/.test(r.evidenceKey))||
    !Number.isSafeInteger(r.occurredAt)||r.occurredAt<0||(restoring?storedCaptureIssue(r):captureReceiptIssue(r)))throw new Error('截图不是完整的已完成账单，请手动选择后核对');
  if(!r.externalKey&&!r.evidenceKey)throw new Error('截图缺少去重依据，请重新识别');
}
export function decodeCaptureInbox(text:string):CaptureInboxState {
  const state=JSON.parse(text) as CaptureInboxState;
  if(state.schema!==1||!Array.isArray(state.items)||state.items.length>5)throw new Error('待核对记录损坏，原文件已保留');
  const ids:string[]=[];
  for(const item of state.items){
    if(!item||typeof item.id!=='string'||!/^[A-Za-z0-9-]{1,80}$/.test(item.id)||ids.includes(item.id)||
      (item.ledgerID!==undefined&&item.ledgerID!==null&&typeof item.ledgerID!=='string')||
      !Number.isSafeInteger(item.createdAt)||item.createdAt<=0)throw new Error('待核对记录损坏，原文件已保留');
    validateReceipt(item.receipt,true);ids.push(item.id);
  }
  return state;
}
export function matchingCapture(a:Receipt,b:Receipt):boolean {
  if(a.direction!==b.direction||distinctWalletPayments(a.externalKey,b.externalKey))return false;
  if(a.externalKey&&paymentComparisonKey(a.externalKey)===paymentComparisonKey(b.externalKey))return true;
  if(sameCaptureEvidence(a.externalKey,a.evidenceKey||'',b.externalKey,b.evidenceKey||''))return true;
  // An older durable queue used the unnormalised merchant. Compare both
  // originals only when both have full second-resolution payment evidence.
  if(!a.evidenceKey||!b.evidenceKey||a.merchant===b.merchant)return false;
  const original=receiptEvidenceText(a);
  return !!original&&original===receiptEvidenceText(b);
}
// An image without a wallet ID may have the same fingerprint as two real
// payments. Never attach either draft, or acknowledge one, based on list order.
export function pendingMatch(items:CaptureItem[],receipt:Receipt):CaptureItem|undefined {
  const matches=items.filter((item:CaptureItem)=>matchingCapture(item.receipt,receipt));
  if(matches.length>1)throw new Error('匹配到多条待核对，请逐笔查看');
  return matches[0];
}
export function enqueueCapture(state:CaptureInboxState,receipt:Receipt,id:string,now:number,ledgerID:string=''):CaptureInboxState {
  validateReceipt(receipt);
  if(!/^[A-Za-z0-9-]{1,80}$/.test(id)||!Number.isSafeInteger(now)||now<=0)throw new Error('截图任务参数无效');
  // A redraw may add fields, but never replace an existing review or its identity.
  if(pendingMatch(state.items,receipt))return state;
  if(state.items.length>=5)throw new Error('已有 5 笔待核对，请处理后再截屏；已有记录已保留');
  const next=decodeCaptureInbox(JSON.stringify(state));
  const item:CaptureItem={id:id,createdAt:now,receipt:JSON.parse(JSON.stringify(receipt)) as Receipt};
  if(ledgerID)item.ledgerID=ledgerID;
  next.items.push(item);return next;
}
/** Never offer the currently displayed draft as a new incoming receipt. */
export function nextCapture(state:CaptureInboxState,excluding:string=''):CaptureItem|undefined {
  const active=state.items.findIndex((item:CaptureItem)=>item.id===excluding);
  if(!state.items.length||(active>=0&&state.items.length===1))return undefined;
  const pending=state.items[(active+1)%state.items.length];
  return pending?JSON.parse(JSON.stringify(pending)) as CaptureItem:undefined;
}
/** The row selected for review or dismissal must still be the exact same draft.
 * An append or reordering is fine. Never fall back to the head of the queue. */
export function selectedCapture(state:CaptureInboxState,expected:CaptureItem):CaptureItem {
  const item=state.items.find((v:CaptureItem)=>v.id===expected.id);
  if(!item||item.createdAt!==expected.createdAt||item.ledgerID!==expected.ledgerID||JSON.stringify(item.receipt)!==JSON.stringify(expected.receipt))
    throw new Error('这笔待核对已变化，请重新选择');
  return JSON.parse(JSON.stringify(item)) as CaptureItem;
}
export function removeCapture(state:CaptureInboxState,id:string):CaptureInboxState {
  return {schema:1,items:state.items.filter((item:CaptureItem)=>item.id!==id)};
}
// A saved selection never carries OCR text, amount, account or merchant back to the UI.
export function captureIdentity(receipt:Receipt):CaptureIdentity {
  return {direction:receipt.direction,externalKey:receipt.externalKey,evidenceKey:receipt.evidenceKey};
}
function sameSaved(row:LedgerRecord,receipt:CaptureIdentity):boolean {
  const order=paymentComparisonKey(receipt.externalKey);
  return str(row,'direction')===receipt.direction&&
    ((!!order&&paymentComparisonKey(str(row,'shortcut_external_key'))===order)||
      sameCaptureEvidence(receipt.externalKey,receipt.evidenceKey||'',str(row,'shortcut_external_key'),str(row,'capture_evidence_key')));
}
export function savedCaptureRows(ledger:Ledger,receipt:CaptureIdentity):LedgerRecord[] {
  return ledger.transactions().filter((r:LedgerRecord)=>sameSaved(r,receipt));
}
export function captureAlreadySaved(ledger:Ledger,receipt:Receipt):boolean {
  return ledger.transactions().some((row:LedgerRecord)=>sameSaved(row,receipt));
}

// A fingerprint is enough to stop a duplicate write, never to discard the draft.
// A second candidate (including another book) requires human review as well.
export function exactSavedCapture(rows:LedgerRecord[],identity:CaptureIdentity,book:string):boolean{
  const order=paymentComparisonKey(identity.externalKey);
  return !!book&&rows.length===1&&str(rows[0],'ledger_id')===book&&str(rows[0],'direction')===identity.direction&&
    /^(?:WECHAT_TXN|ALIPAY_TXN):[A-Za-z0-9]{16,64}$/.test(order)&&
    paymentComparisonKey(str(rows[0],'shortcut_external_key'))===order;
}
export function canClearPosted(item:CaptureItem,rows:LedgerRecord[],book:string):boolean{
  return item.ledgerID===book&&exactSavedCapture(rows,item.receipt,book);
}


/** Returning to the app only opens a fresh, unseen item. Older items remain manually reviewable. */
export function pendingForReview(items:CaptureItem[],seen:string[],now:number,book?:string):CaptureItem|undefined{
  if(!Number.isSafeInteger(now))return undefined;
  return items.slice().reverse().find((item:CaptureItem)=>(book===undefined||!!book&&item.ledgerID===book)&&!seen.includes(item.id)&&
    item.createdAt<=now&&now-item.createdAt<=120000);
}

// Remove only the reviewed snapshots. One stale target cancels the whole removal.
// A capture arriving while the dialog is open must survive.
export function removeSelectedCaptures(state:CaptureInboxState,expected:CaptureItem[]):CaptureInboxState {
  const ids=new Set<string>();
  for(const item of expected){
    if(ids.has(item.id))throw new Error('待核对选择有重复，请重新选择');
    ids.add(selectedCapture(state,item).id);
  }
  return ids.size?{schema:1,items:state.items.filter((i:CaptureItem)=>!ids.has(i.id))}:state;
}
