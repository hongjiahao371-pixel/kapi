import { Ledger, LedgerRecord, num, str } from './Ledger';
import { categoryPaths } from './Categories';

// For a newly created local store only. Preserve rule matching order and all
// established ledgers' IDs, sort keys, archive flags and user-defined icons.
export function starterCategoryPaths(direction:string):string[]{
  const roots=direction==='EXPENSE'
    ?['餐饮','交通','购物','居住','娱乐','医疗','教育','通讯','日用','人情','其他','育儿','旅行','宠物']
    :['工资','奖金','兼职','理财','报销','其他','退款','红包'];
  const paths=categoryPaths(direction);
  for(const path of paths){
    const parent=path.split('/')[0];
    if(!roots.includes(parent))roots.push(parent);
  }
  return roots.concat(paths.filter((path:string)=>path.includes('/')));
}

export function categoryRows(book:Ledger,ledger:string,direction:string):LedgerRecord[]{
  return book.active('category').filter((row:LedgerRecord)=>str(row,'ledger_id')===ledger&&str(row,'kind')===direction)
    .sort((a:LedgerRecord,b:LedgerRecord)=>num(a,'sort_order')-num(b,'sort_order'));
}

export function browseCategories(book:Ledger,ledger:string,direction:string,parent:string,query:string):LedgerRecord[]{
  const rows=categoryRows(book,ledger,direction);
  const term=query.trim().toLowerCase().replace(/／/g,'/');
  const names=new Map<string,string>();
  rows.forEach((r:LedgerRecord)=>names.set(r.entity_id,str(r,'name')));
  return rows.filter((r:LedgerRecord)=>{
    const pid=str(r,'parent_id');
    const name=names.get(pid)||'';
    if(term)return ((name?name+'/':'')+str(r,'name')).toLowerCase().includes(term);
    if(parent)return pid===parent;
    return !pid||!names.has(pid);
  });
}

export function frequentCategories(book:Ledger,ledger:string,direction:string):LedgerRecord[]{
  const pool=categoryRows(book,ledger,direction);
  const ranks=new Map<string,number>();
  book.transactions().filter((row:LedgerRecord)=>str(row,'ledger_id')===ledger&&str(row,'direction')===direction)
    .slice(0,80).forEach((r:LedgerRecord,i:number)=>{
      const id=str(r,'category_id');
      if(id)ranks.set(id,(ranks.get(id)??(80-i))+100);
    });
  return pool.filter((r:LedgerRecord)=>ranks.has(r.entity_id)).sort((a:LedgerRecord,b:LedgerRecord)=>(ranks.get(b.entity_id)||0)-(ranks.get(a.entity_id)||0)).slice(0,4);
}

export function createCategory(book:Ledger,id:string,ledger:string,direction:string,parent:string,input:string,icon:string):void {
  const name=input.trim(),symbol=icon.trim();
  if(!name||name.length>32||symbol.length>8)throw new Error('请核对分类名称与图标');
  if(!['EXPENSE','INCOME'].includes(direction)||!id||book.find('category',id))throw new Error('请重新选择收支类型');
  const rows=categoryRows(book,ledger,direction);
  if(parent&&!rows.some((r:LedgerRecord)=>r.entity_id===parent&&!str(r,'parent_id')))throw new Error('大分类已变化，请重新选择');
  const siblings=rows.filter((r:LedgerRecord)=>str(r,'parent_id')===parent);
  if(siblings.some((r:LedgerRecord)=>str(r,'name').trim()===name))throw new Error('同一级已有这个分类');
  // Android stores sort_order as a signed Int; timestamps would overflow on Android.
  const last=siblings.reduce((v:number,r:LedgerRecord)=>Math.max(v,num(r,'sort_order')),0);
  book.edit('category',id,{ledger_id:ledger,name:name,parent_id:parent||null,kind:direction,icon:symbol||null,sort_order:Math.min(2147483647,last+1)});
}
