import { Ledger, Draft, accountAvailable, str } from './Ledger';

export interface NextEntry {
  direction:string;
  category:string;
  account:string;
}
// Explicit allowlist. Never copy a transaction, receipt or payment identity.
export function nextEntry(l:Ledger,d:Draft,book:string,keepAccount:boolean,keepCategory:boolean):NextEntry{
  const blank:NextEntry={direction:'EXPENSE',category:'',account:''};
  if(!book||book!==d.ledgerID||!['EXPENSE','INCOME'].includes(d.direction))return blank;
  const acc=l.find('account',d.accountID),cat=l.find('category',d.categoryID);
  if(keepAccount&&acc&&accountAvailable(acc,book)&&(str(acc,'currency')||'CNY')==='CNY')blank.account=acc.entity_id;
  if(keepCategory&&cat&&!cat.deleted&&str(cat,'ledger_id')===book&&str(cat,'kind')===d.direction){
    blank.category=cat.entity_id;
    blank.direction=d.direction;
  }
  return blank;
}
