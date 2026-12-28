import { moneyText,num,str } from './Ledger';
import { ImportPreviewRow, sourceCategory } from './SmartImport';

export const IMPORT_VIEWS:string[]=['全部','待修正','疑似重复','已存在','可恢复','未分类','默认账户','已选','未选'];
export function importInView(i:ImportPreviewRow,view:string):boolean {
 switch(view){
  case '全部':return true;
  case '待修正':return i.errors.length>0;
  case '疑似重复':return !!i.duplicateID&&!i.exactDuplicate;
  case '已存在':return i.exactDuplicate;
  case '可恢复':return !!i.restoreRow&&i.selectable;
  case '未分类':return i.selectable&&!i.restoreRow&&i.row.direction!=='TRANSFER'&&!i.categoryID;
  case '默认账户':return i.selectable&&!!i.fallbackAccount;
  case '已选':return i.selected;
  case '未选':return !i.selected;
 }
 return false;
}
export function importPickable(i:ImportPreviewRow):boolean {
 return i.selectable&&!i.row.ignored&&!i.exactDuplicate&&!i.errors.length&&
   (!i.duplicateID||i.allowDuplicate)&&(!i.restoreRow||!!i.allowRestore);
}
// "只选新账单" must never grant consent for a suspected duplicate or a restoration.
export function selectImportRows(items:ImportPreviewRow[],selected:boolean,view:string=''):ImportPreviewRow[]{
 return items.map((i:ImportPreviewRow):ImportPreviewRow=>{
  if(view&&!importInView(i,view))return i;
  if(i.restoreRow||i.duplicateID){i.allowRestore=false;i.allowDuplicate=false;}
  i.selected=selected&&importPickable(i);
  return i;
 });
}
export interface ImportReviewCounts {
 selected:number;restored:number;errors:number;unclassified:number;fallback:number;duplicates:number;
 suspected:number;confirmed:number;deleted:number;income:number;expense:number;transfers:number;
}
export function importCounts(items:ImportPreviewRow[]):ImportReviewCounts{
 const c:ImportReviewCounts={selected:0,restored:0,errors:0,unclassified:0,fallback:0,duplicates:0,suspected:0,confirmed:0,deleted:0,income:0,expense:0,transfers:0};
 for(const i of items){
  if(i.errors.length)c.errors++;
  if(i.exactDuplicate)c.duplicates++;
  else if(i.duplicateID)c.suspected++;
  if(i.restoreRow)c.deleted++;
  if(!i.selected||!importPickable(i))continue;
  c.selected++;
  if(i.duplicateID)c.confirmed++;
  if(i.restoreRow)c.restored++;
  if(importInView(i,'未分类'))c.unclassified++;
  if(importInView(i,'默认账户'))c.fallback++;
  const original=i.restoreRow;
  const dir=original?(str(original,'to_account_id')?'TRANSFER':str(original,'direction')):i.row.direction;
  const value=original?num(original,'amount_minor'):i.row.amountMinor;
  if(dir==='EXPENSE')c.expense+=value;
  else if(dir==='INCOME'&&original&&str(original,'refund_of_id'))c.expense-=value;
  else if(dir==='INCOME')c.income+=value;
  else if(dir==='TRANSFER')c.transfers++;
 }
 return c;
}
export function importTotals(c:ImportReviewCounts):string{
 if(!Number.isSafeInteger(c.income)||!Number.isSafeInteger(c.expense))return '合计金额超出安全精度，请分批导入';
 return '净支出 ¥'+moneyText(c.expense)+' · 收入 ¥'+moneyText(c.income)+(c.transfers?' · 划转 '+c.transfers+' 笔':'');
}
export function originalCategoryText(items:ImportPreviewRow[]):string {
 const paths=new Set<string>();
 for(const item of items){
  const path=sourceCategory(item);
  if(path)paths.add((item.row.direction==='INCOME'?'收入/':'支出/')+path);
 }
 if(!paths.size)return '';
 return paths.size+' 种原分类，含 '+Array.from(paths).slice(0,3).join('、')+(paths.size>3?' 等':'');
}
export function importReviewMessage(items:ImportPreviewRow[],fallback:string,preserve:boolean=false):string{
 const c=importCounts(items);
 const lines:string[]=['全部页面合计，新增 '+(c.selected-c.restored)+' 笔，恢复 '+c.restored+' 笔',importTotals(c)];
 if(c.confirmed)lines.push('含已核对为另笔交易的疑似重复 '+c.confirmed+' 笔');
 if(c.fallback)lines.push('使用默认账户「'+(fallback||'待核对')+'」'+c.fallback+' 笔');
 const kept=preserve?items.filter((i:ImportPreviewRow)=>!!sourceCategory(i)).length:0;
 if(kept)lines.push('保留 '+kept+' 笔原分类，撤销本次导入仍保留新建的分类');
 if(c.unclassified>kept)lines.push('保留未分类 '+(c.unclassified-kept)+' 笔');
 if(c.restored)lines.push('恢复原账单，保留原有信息');
 if(items.length>c.selected)lines.push('跳过 '+(items.length-c.selected)+' 行，含待修正 '+c.errors+' 行');
 return lines.join('\n');
}
