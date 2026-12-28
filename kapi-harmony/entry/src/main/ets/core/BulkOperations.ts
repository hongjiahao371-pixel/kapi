import { Ledger, LedgerRecord, str, Scalar, accountAvailable } from './Ledger';
import { familyEditable } from './Family';
export interface BulkChange {ids:string[];sourceBook:string;categoryID?:string;destinationBook?:string;}
export function bulkOrganize(l:Ledger,change:BulkChange):number {
 if(!change.ids.length||change.ids.length>1000||new Set(change.ids).size!==change.ids.length)throw new Error('请选择1–1000条不同账单');if(change.categoryID===undefined&&!change.destinationBook)throw new Error('请选择批量操作');const work=l.clone(),destination=change.destinationBook||change.sourceBook,book=l.find('ledger',destination);if(!book||book.deleted)throw new Error('目标账本不存在');const moving=destination!==change.sourceBook;
 const selected=change.ids.map(id=>{const r=work.find('txn',id);if(!r||r.deleted||str(r,'ledger_id')!==change.sourceBook||!familyEditable(work,r,work.familyMemberID))throw new Error('所选账单已变化或由其他家庭成员记录，请重新选择');return r;});
 selected.forEach(r=>{const fields:Record<string,Scalar>={};if(moving){if([str(r,'account_id'),str(r,'to_account_id')].filter(Boolean).some(id=>{const a=work.find('account',id);return !a||!accountAvailable(a,destination);}))throw new Error('目标账本不能使用所选账户，请先调整账户范围');if(str(r,'refund_of_id')&&!change.ids.includes(str(r,'refund_of_id'))||work.transactions().some(other=>str(other,'refund_of_id')===r.entity_id&&!change.ids.includes(other.entity_id)))throw new Error('退款与原消费需要一起移动');fields['ledger_id']=destination;fields['category_id']=null;}
 if(change.categoryID!==undefined){if(str(r,'to_account_id'))throw new Error('账户转账不设置收支分类');if(change.categoryID){const c=work.find('category',change.categoryID);if(!c||c.deleted||str(c,'ledger_id')!==destination||str(c,'kind')!==str(r,'direction'))throw new Error('分类与所选账单的收支方向或目标账本不一致');}fields['category_id']=change.categoryID||null;fields['source']='MANUAL';}work.edit('txn',r.entity_id,fields);});l.state=work.state;return selected.length;
}

/** Select only loaded bills the user can recategorize. Transfers and linked refunds may still be moved together manually. */
export function bulkCategoryIDs(l:Ledger,rows:LedgerRecord[],book:string,direction:string):string[]{
 if(!['EXPENSE','INCOME'].includes(direction))return [];
 return rows.filter((r:LedgerRecord)=>r.entity==='txn'&&!r.deleted&&str(r,'ledger_id')===book&&str(r,'direction')===direction&&
  !str(r,'to_account_id')&&!str(r,'refund_of_id')&&familyEditable(l,r,l.familyMemberID)).map((r:LedgerRecord)=>r.entity_id);
}
