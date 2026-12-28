import {CaptureItem, captureAlreadySaved, matchingCapture} from './CaptureInbox';
import {captureReceiptIssue, receiptEvidenceText} from './QuickCapture';
import {Ledger, LedgerRecord, Draft, str, num, parseMoney, moneyText, receiptMerchantIdentity} from './Ledger';
import {merchantKey, resolve, Control} from './CategoryIntelligence';
import {receiptCurrency} from './AmountTools';
import {parseReceipt} from './Receipt';
import {saveReviewedBill} from './Operations';

export interface CaptureCandidate {item:CaptureItem;accountID:string;categoryID:string;line:string;}
export interface CapturePlan {ready:CaptureCandidate[];held:number;summary:string;}

function nearby(item:CaptureItem,merchant:string,time:number,amount:number):boolean{
  const r=item.receipt;
  return Math.abs(r.occurredAt-time)<=60000&&parseMoney(r.amount)===amount&&
    receiptMerchantIdentity(merchant)===receiptMerchantIdentity(r.merchant);
}

// Only completed, unambiguous purchases qualify. Income requires an explicit destination,
// and a refund must retain the choice of original expense. No default account in a batch.
function candidate(l:Ledger,book:string,item:CaptureItem,items:CaptureItem[],controls:Control[],learning:boolean):CaptureCandidate|undefined{
  const r=item.receipt;
  if(!book||item.ledgerID!==book||!r.account||r.direction!=='EXPENSE'||!merchantKey(r.merchant)||r.merchant.length>64||
     !r.occurredAt||r.timeCandidate||captureReceiptIssue(r)||!receiptEvidenceText(r)||
     !/^(?:(?:ALIPAY|WECHAT)(?:_TXN)?:[a-zA-Z0-9]{16,64}|SCREEN_CAPTURE:[a-f0-9]{64})$/.test(r.externalKey)||
     r.category.personalCode||/退款|退回|冲正|撤销|转账|划转|还款|提现|红包/.test(r.raw)||
     captureAlreadySaved(l,r))return undefined;
  // Reinterpret an old queue with today's parser. Any drift requires an explicit review.
  const fresh=parseReceipt(r.raw);
  if(fresh.warnings.length||fresh.direction!==r.direction||fresh.occurredAt!==r.occurredAt||fresh.amount!==r.amount||
     fresh.account!==r.account||fresh.merchant!==r.merchant||fresh.note!==r.note||
     (fresh.externalKey?fresh.externalKey!==r.externalKey:(!r.externalKey.startsWith('SCREEN_CAPTURE:')||!r.evidenceKey))||
     fresh.category.personalCode)return undefined;
  const fx=receiptCurrency(r.raw);
  if(fx&&(fx.conflict||fx.code!=='CNY'||parseMoney(fx.value)!==parseMoney(r.amount)))return undefined;
  const accounts=l.active('account').filter((a:LedgerRecord)=>l.accountAvailable(a,book)&&str(a,'name')===r.account);
  if(accounts.length!==1||str(accounts[0],'currency')!=='CNY')return undefined;
  const aid=accounts[0].entity_id;
  const amount=parseMoney(r.amount);
  if(items.some((o:CaptureItem)=>o.id!==item.id&&(matchingCapture(r,o.receipt)||nearby(item,o.receipt.merchant,o.receipt.occurredAt,parseMoney(o.receipt.amount)))))return undefined;
  if(l.state.rows.some((t:LedgerRecord)=>t.entity==='txn'&&str(t,'direction')===r.direction&&
     (nearby(item,str(t,'merchant'),num(t,'occurred_at'),num(t,'amount_minor'))||
      str(t,'shortcut_external_key')===r.externalKey||!!r.evidenceKey&&str(t,'capture_evidence_key')===r.evidenceKey)))return undefined;
  const off:Control={ledger:book,direction:r.direction,merchant:merchantKey(r.merchant)||'',enabled:false,ignored:[]};
  const decision=resolve(l,r.merchant,r.note,r.raw,r.direction,aid,book,learning?controls:[off]);
  if(!decision.categoryId||decision.needsReview||decision.candidates.length!==1)return undefined;
  const c=l.find('category',decision.categoryId);
  if(!c||c.deleted)return undefined;
  const path=l.categoryPath(c);
  if(!path||/^(其他|未分类)(\/|$)/.test(path))return undefined;
  const at=new Date(r.occurredAt);
  const dt=at.getFullYear()+'-'+String(at.getMonth()+1).padStart(2,'0')+'-'+String(at.getDate()).padStart(2,'0')+
    ' '+String(at.getHours()).padStart(2,'0')+':'+String(at.getMinutes()).padStart(2,'0')+':'+String(at.getSeconds()).padStart(2,'0');
  return {item:item,accountID:aid,categoryID:c.entity_id,line:r.merchant+' · ¥'+moneyText(amount)+'\n'+path+' · '+r.account+' · '+dt};
}

export function capturePlan(l:Ledger,book:string,items:CaptureItem[],controls:Control[],learning:boolean):CapturePlan{
  if(!items.length||items.length>5||new Set(items.map((i:CaptureItem)=>i.id)).size!==items.length)throw new Error('待办已变化，请重新核对');
  const ready:CaptureCandidate[]=[];
  let total=0;
  for(const item of items){
    const row=candidate(l,book,item,items,controls,learning);
    if(row){total+=parseMoney(item.receipt.amount);ready.push(row);}
  }
  const held=items.length-ready.length;
  const summary='「'+l.name('ledger',book)+'」支出 ¥'+moneyText(total)+'\n\n'+ready.map((r:CaptureCandidate)=>r.line).join('\n\n')+
    (held?'\n\n另有 '+held+' 笔需逐笔核对，本次保留。':'');
  return {ready:ready,held:held,summary:summary};
}

export function saveCapturePlan(l:Ledger,book:string,items:CaptureItem[],expected:CapturePlan,controls:Control[],learning:boolean,makeID:()=>string):void{
  const current=capturePlan(l,book,items,controls,learning);
  if(!current.ready.length||JSON.stringify(expected)!==JSON.stringify(current))throw new Error('待办或分类已变化，请重新核对');
  const work=l.clone();
  for(const entry of current.ready){
    const id=makeID(),r=entry.item.receipt;
    if(!id||work.find('txn',id))throw new Error('账单编号冲突，请重试');
    const draft:Draft={id:id,ledgerID:book,direction:r.direction,accountID:entry.accountID,categoryID:entry.categoryID,
      amount:r.amount,occurredAt:r.occurredAt,merchant:r.merchant,note:r.note,externalKey:r.externalKey,evidenceKey:r.evidenceKey};
    saveReviewedBill(work,{draft:draft,automatic:true,categoryUserChosen:false,excludeBudget:false,tags:[]});
  }
  l.state=work.state;
}
