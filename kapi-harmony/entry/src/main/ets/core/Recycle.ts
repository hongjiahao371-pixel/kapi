import {Ledger,LedgerRecord,num,str,accountInScope,distinctWalletPayments,receiptMerchantIdentity} from './Ledger';
import {familyEditable} from './Family';
export function restoreRecord(l:Ledger,entity:string,id:string):void {
 if(entity==='category'){const row=l.find(entity,id);if(!row)throw new Error('分类不存在');const parent=str(row,'parent_id');if(parent&&l.find('category',parent)?.deleted)throw new Error('请先恢复对应的大分类');if(l.active('category').some((r:LedgerRecord)=>r.entity_id!==id&&str(r,'ledger_id')===str(row,'ledger_id')&&str(r,'kind')===str(row,'kind')&&str(r,'parent_id')===parent&&str(r,'name')===str(row,'name')))throw new Error('已有同名分类，请先调整名称');}
 if(entity==='txn'){
  // An account can change currency while all its bills are in the recycle bin.
  // Only legacy accounts without a currency marker default to CNY.
  const row=l.find(entity,id);
  if(row?.deleted){
   for(const field of ['account_id','to_account_id']){
    const account=str(row,field);
    if(!account)continue;
    const currency=l.find('account',account)?.values['currency'];
    if(currency!==undefined&&currency!==null&&currency!==''&&currency!=='CNY')
     throw new Error('关联账户币种已变化，恢复人民币账单前请先核对原账户');
   }
  }
 }
 l.restoreEntity(entity,id);
}
export function recycled(l:Ledger,book:string,kind:string,search:string):LedgerRecord[] {
  const q=search.trim().toLowerCase();
  if(!['txn','category'].includes(kind))return [];
  return l.state.rows.filter((r:LedgerRecord)=>r.deleted&&r.entity===kind&&str(r,'ledger_id')===book&&
    (!q||[str(r,'merchant'),str(r,'note'),str(r,'name')].some((s:string)=>s.toLowerCase().includes(q))))
    .sort((a:LedgerRecord,b:LedgerRecord)=>b.del_fv.l-a.del_fv.l);
}

// Authoritative order IDs and capture fingerprints are checked by Ledger.restoreEntity even after confirmation.
// For weaker matches, bind confirmation to the exact candidates the user reviewed.
export function similarToDeleted(l:Ledger,row:LedgerRecord):LedgerRecord[] {
  if(row.entity!=='txn'||!row.deleted)return [];
  const key=str(row,'shortcut_external_key'),name=receiptMerchantIdentity(str(row,'merchant'));
  return l.transactions().filter((r:LedgerRecord)=>str(r,'ledger_id')===str(row,'ledger_id')&&str(r,'direction')===str(row,'direction')&&
    num(row,'amount_minor')===num(r,'amount_minor')&&Math.abs(num(row,'occurred_at')-num(r,'occurred_at'))<=60000&&
    !distinctWalletPayments(key,str(r,'shortcut_external_key'))&&
    str(row,'to_account_id')===str(r,'to_account_id')&&
    (!str(row,'to_account_id')||str(r,'account_id')===str(row,'account_id'))&&
    ((!name||!str(r,'merchant'))?str(row,'account_id')===str(r,'account_id'):receiptMerchantIdentity(str(r,'merchant'))===name));
}
export function similarKey(rows:LedgerRecord[]):string {
  return rows.length?JSON.stringify(rows.map((r:LedgerRecord)=>[r.entity_id,String(r.lamport)])):'';
}
export function restoreChecked(l:Ledger,book:string,expected:LedgerRecord,reviewedSimilarID:string=''):void {
  const r=l.find(expected.entity,expected.entity_id),b=l.find('ledger',book);
  if(!b||b.deleted||!r||!r.deleted||str(r,'ledger_id')!==book||JSON.stringify(r)!==JSON.stringify(expected))
    throw new Error('记录或账本已变化，请重新核对');
  if(r.entity==='category'){
    const parent=str(r,'parent_id'),p=l.find('category',parent);
    if(!str(r,'name').trim()||!['EXPENSE','INCOME'].includes(str(r,'kind')))throw new Error('分类信息不完整');
    if(parent&&(!p||p.deleted||str(p,'ledger_id')!==book||str(p,'kind')!==str(r,'kind')))throw new Error('请先恢复对应的大分类');
  }else if(r.entity==='txn'){
    if(!familyEditable(l,r,l.familyMemberID))throw new Error('仅记录者可以恢复这笔家庭账单');
    const from=str(r,'account_id'),to=str(r,'to_account_id'),dir=str(r,'direction');
    const amount=num(r,'amount_minor'),at=num(r,'occurred_at');
    if(!Number.isSafeInteger(amount)||amount<=0||!Number.isSafeInteger(at)||at<=0||!['EXPENSE','INCOME'].includes(dir))throw new Error('账单信息不完整，无法恢复');
    if(!from||from===to||[from,to].some((id:string)=>{
      if(!id)return false;
      const a=l.find('account',id);return !a||!accountInScope(a,book);
    }))throw new Error('关联账户已删除或不属于此账本，请先核对账户');
    const cid=str(r,'category_id'),category=l.find('category',cid);
    if(cid&&(!category||category.deleted||str(category,'ledger_id')!==book||str(category,'kind')!==dir))throw new Error('原分类不可用，请先核对或恢复分类');
    if(similarKey(similarToDeleted(l,r))!==reviewedSimilarID)throw new Error('相近账单需在回收站重新核对');
  }else throw new Error('此类型暂不支持恢复');
  restoreRecord(l,r.entity,r.entity_id);
}

