import { CATALOG, CategoryRule } from './CategoryCatalog';
import { categoryPaths } from './Categories';
import { Ledger, LedgerRecord, str } from './Ledger';
import { ImportPreviewRow } from './SmartImport';

interface Option { key:string; direction:string; name:string; }
interface Bill { index:number; direction:string; keywords:string[]; }
interface Answer { index:number; categoryKey:string; confidence:number; }
interface Reply { suggestions:Answer[]; }
export interface ImportSuggestionPlan { prompt:string; bills:Bill[]; indices:number[]; identities:string[]; options:Option[]; ids:string[]; }
export interface ImportSuggestion { index:number; identity:string; categoryID:string; path:string; }

// Only dictionary entries leave the device. Never serialize an original cell or a local identifier.
const words:string[]=['烘焙','咖啡','鲜果','生鲜','简餐','小吃','面馆','餐厅','茶饮','便利店','菜场','出行','加油','公交','地铁','停车','书店','文具','理发','药房','医院','酒店','民宿','健身','网费','电费','工资','奖金','报销','利息'];
CATALOG.product.concat(CATALOG.productFallback,CATALOG.expense,CATALOG.income).forEach((rule:CategoryRule)=>{
  for(const word of rule.keywords)if(/^[一-龥a-zA-Z]{2,16}$/.test(word)&&!words.includes(word))words.push(word);
});
export function suggestionEligible(i:ImportPreviewRow):boolean {
  return i.selected&&!i.restoreRow&&i.selectable&&i.row.selectable&&!i.errors.length&&!i.row.errors.length&&!!i.accountID&&
    !i.categoryID&&!i.exactDuplicate&&(!i.duplicateID||i.allowDuplicate)&&!i.row.ignored&&!i.toAccountID&&!i.row.toAccount&&
    ['EXPENSE','INCOME'].includes(i.row.direction);
}
function identity(i:ImportPreviewRow):string {
  return JSON.stringify([i.row.index,i.row.externalKey,i.row.direction,i.row.occurredAt,i.row.amountMinor,i.row.merchant,
    i.row.category,i.row.note,i.accountID,i.duplicateID]);
}
export function planImportSuggestions(items:ImportPreviewRow[],ledger:Ledger,book:string):ImportSuggestionPlan {
  const bills:Bill[]=[],indices:number[]=[],identities:string[]=[],options:Option[]=[],ids:string[]=[];
  for(const item of items){
    if(!suggestionEligible(item))continue;
    const row=item.row;
    const text=[row.merchant,row.category,row.note].join(' ').toLowerCase();
    const keywords=words.filter((w:string)=>text.includes(w.toLowerCase())).slice(0,8);
    if(!keywords.length)continue;
    if(indices.includes(row.index))throw new Error('导入行重复，请重新选择文件');
    bills.push({index:bills.length,direction:row.direction,keywords:keywords});
    indices.push(row.index);identities.push(identity(item));
    if(bills.length===20)break;
  }
  const expense=categoryPaths('EXPENSE'),income=categoryPaths('INCOME');
  ledger.active('category').forEach((cat:LedgerRecord)=>{
    const direction=str(cat,'kind');
    if(str(cat,'ledger_id')!==book||!bills.some((b:Bill)=>b.direction===direction))return;
    const name=ledger.categoryPath(cat);
    if(!(direction==='EXPENSE'?expense:income).includes(name))return;
    if(options.length>=500)throw new Error('分类过多，请使用本地匹配');
    options.push({key:'C'+options.length,direction:direction,name:name});ids.push(cat.entity_id);
  });
  const prompt='按关键词为账单选择同一收支方向的已有分类。无法确定时省略，只输出 JSON {"suggestions":[{"index":0,"categoryKey":"C0","confidence":0.8}]}。\n'+JSON.stringify({categories:options,bills:bills});
  return {prompt:prompt,bills:bills,indices:indices,identities:identities,options:options,ids:ids};
}
export function parseImportSuggestions(raw:string,plan:ImportSuggestionPlan):ImportSuggestion[] {
  const invalid='AI 分类建议无效，请重新分析或手动选择';
  if(raw.length>128*1024)throw new Error(invalid);
  let reply:Reply;
  try{reply=JSON.parse(raw.trim().replace(/^```(?:json)?\s*/i,'').replace(/\s*```$/,'')) as Reply;}catch{throw new Error(invalid);}
  if(!reply||!Array.isArray(reply.suggestions)||reply.suggestions.length>plan.bills.length||Object.keys(reply).length!==1)throw new Error(invalid);
  const result:ImportSuggestion[]=[],seen:number[]=[];
  for(const s of reply.suggestions){
    if(!s||!Number.isInteger(s.index)||!plan.bills[s.index]||seen.includes(s.index)||!Number.isFinite(s.confidence)||
      s.confidence<0||s.confidence>1||Object.keys(s).length!==3)throw new Error(invalid);
    seen.push(s.index);
    const slot=plan.options.findIndex((o:Option)=>o.key===s.categoryKey&&o.direction===plan.bills[s.index].direction);
    if(slot<0)throw new Error(invalid);
    if(s.confidence>=0.65)result.push({index:plan.indices[s.index],identity:plan.identities[s.index],categoryID:plan.ids[slot],path:plan.options[slot].name});
  }
  return result;
}
export function suggestionCurrent(s:ImportSuggestion,i:ImportPreviewRow,ledger:Ledger,book:string):boolean {
  const cat=ledger.find('category',s.categoryID);
  return suggestionEligible(i)&&i.row.index===s.index&&identity(i)===s.identity&&!!cat&&!cat.deleted&&
    str(cat,'ledger_id')===book&&str(cat,'kind')===i.row.direction&&ledger.categoryPath(cat)===s.path;
}
