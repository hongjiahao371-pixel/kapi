import { Ledger, str } from './Ledger';
import { familyEditable } from './Family';
import { importHash } from './ImportHash';

export const VOUCHER_LIMIT:number=4;
export const VOUCHER_BYTES:number=3*1024*1024;

// Never derive an attachment key from amount, merchant, screenshot, trade number,
// current list index or draft. A deliberate second posting has its own row ID.
export function voucherKey(l:Ledger,namespace:string,book:string,space:string,member:string,id:string):string{
  const r=l.find('txn',id);
  if(!namespace||!id||!book||!!space!==!!member||l.familyMemberID!==member||
    !r||r.deleted||str(r,'ledger_id')!==book||!familyEditable(l,r,member))
    throw new Error('原账单已变化或不可编辑，请重新打开');
  return importHash(JSON.stringify([namespace,book,space,member,id]));
}
export function voucherFile(key:string,name:string):boolean{
  return /^[0-9a-f]{64}$/.test(key)&&name.startsWith(key+'-')&&/^[a-f0-9]{64}-[a-f0-9]{64}\.jpg$/.test(name);
}
export function newVoucherName(key:string,digest:string,existing:string[],size:number):string {
  const name=key+'-'+digest+'.jpg';
  if(!voucherFile(key,name)||!Number.isSafeInteger(size)||size<1||size>VOUCHER_BYTES)
    throw new Error('凭证压缩后须在 3 MB 以内');
  if(existing.includes(name))throw new Error('此凭证已添加');
  if(existing.filter((v:string)=>voucherFile(key,v)).length>=VOUCHER_LIMIT)
    throw new Error('每笔最多保存 4 张凭证');
  return name;
}
