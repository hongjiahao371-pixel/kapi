import { Ledger, LedgerRecord, str, num, moneyText } from './Ledger';
import { ImportTable, ImportParsed, parseImport, IMPORT_MAX_BYTES } from './SmartImport';
import { importHash } from './ImportHash';
import { parseConversion } from './AmountTools';

// Android TransferFile v1 contains display names, never local primary keys or NAS credentials.
interface TimeInfo {selectedAt:number;source:string;precision?:string;malformed?:boolean;}
interface TransferRow {
  occurredAt:number;direction:string;amountMinor:number;merchant?:string|null;note?:string|null;
  category?:string|null;account?:string|null;toAccount?:string|null;source?:string;externalKey?:string|null;
  excludeFromBudget?:boolean;currencyConversionJson?:string|null;timeEvidence?:TimeInfo|null;
}
interface TransferFile {format:string;version:number;exportedAt:number;rows:TransferRow[];}
function checkedTime(value:TimeInfo|undefined|null,at:number):TimeInfo|null{
  if(!value||value.selectedAt!==at||typeof value.source!=='string'||value.source.length>64||typeof value.precision!=='string'||value.precision.length>16)return null;
  return {selectedAt:at,source:value.source,precision:value.precision,malformed:value.malformed===true};
}
function timeForExport(row:LedgerRecord):TimeInfo|null{
  try{return checkedTime(JSON.parse(str(row,'time_evidence_json')) as TimeInfo,num(row,'occurred_at'));}catch{return null;}
}
export function exportTransfer(l:Ledger,book:string):string{
  const doc:TransferFile={format:'kapi-ledger',version:1,exportedAt:Date.now(),rows:[]};
  l.transactions().filter((r:LedgerRecord)=>str(r,'ledger_id')===book).forEach((r:LedgerRecord)=>{
    const from=str(r,'account_id'),to=str(r,'to_account_id'),category=l.find('category',str(r,'category_id'));
    const acct=l.name('account',from),target=to?l.name('account',to):'';
    if(to&&(!acct||!target||acct===target))throw new Error('有一笔转账的账户缺失或重名，请先核对，避免把转账算成支出');
    const fx=str(r,'currency_conversion_json');
    if(fx)parseConversion(fx,num(r,'amount_minor'));
    doc.rows.push({occurredAt:num(r,'occurred_at'),amountMinor:num(r,'amount_minor'),direction:str(r,'direction'),
      merchant:str(r,'merchant'),note:str(r,'note'),category:category?l.categoryPath(category):null,account:acct||null,
      toAccount:target||null,source:str(r,'source')||'MANUAL',externalKey:str(r,'shortcut_external_key')||null,
      excludeFromBudget:r.values['exclude_from_budget']===true,currencyConversionJson:fx||null,timeEvidence:timeForExport(r)});
  });
  if(!doc.rows.length)throw new Error('当前账本没有可导出的流水');
  return JSON.stringify(doc);
}
function clean(value:string|undefined|null):string{
  if(value===null||value===undefined)return '';
  if(typeof value!=='string'||value.length>8192)throw new Error('账单 JSON 包含异常字段');
  return value.trim();
}
export function readTransfer(text:string):ImportParsed{
  if(text.length>IMPORT_MAX_BYTES)throw new Error('账单超过 20 MB');
  let doc:TransferFile;
  try{doc=JSON.parse(text.trim()) as TransferFile;}catch{throw new Error('账单 JSON 不完整，请重新导出');}
  if(doc&&doc.format==='guizhang-harmony-ledger')throw new Error('这是本机备份，请在「隐私与数据」中合并恢复');
  if(!doc||doc.format!=='kapi-ledger'||doc.version!==1||!Array.isArray(doc.rows)||!doc.rows.length||doc.rows.length>100000)throw new Error('仅支持归账导出的流水 JSON v1，请勿选择整机备份');
  const table:ImportTable={source:'BILL_GENERIC',headerRow:0,headers:['交易时间','收支','金额','商户','备注','分类','账户','转入账户','交易号','不计预算','原币换算信息','时间依据'],
    records:[],mapping:{time:0,direction:1,amount:2,merchant:3,note:4,category:5,account:6,toAccount:7,id:8,excludeBudget:9},transferJSON:true};
  const seen:Record<string,number>={};
  doc.rows.forEach((r:TransferRow,i:number)=>{
    if(!r||!['EXPENSE','INCOME'].includes(r.direction)||!Number.isSafeInteger(r.amountMinor)||r.amountMinor<=0||r.amountMinor>99999999999||
      !Number.isSafeInteger(r.occurredAt)||r.occurredAt<946684800000||r.occurredAt>=4133980800000||
      (r.excludeFromBudget!==undefined&&typeof r.excludeFromBudget!=='boolean'))throw new Error('第 '+(i+1)+' 条的金额、方向、预算或时间无效');
    const target=clean(r.toAccount),from=clean(r.account),merchant=clean(r.merchant),note=clean(r.note),category=clean(r.category);
    if(r.toAccount!==undefined&&r.toAccount!==null&&(!target||!from||r.direction!=='EXPENSE'))throw new Error('第 '+(i+1)+' 条转账的方向或账户不完整');
    const fx=clean(r.currencyConversionJson);
    if(fx)try{parseConversion(fx,r.amountMinor);}catch{throw new Error('第 '+(i+1)+' 条原币与折合金额不一致，请核对后再导入');}
    const evidence=checkedTime(r.timeEvidence,r.occurredAt);
    let id=clean(r.externalKey);
    if(!id){
      // Preserve multiplicity across exports while avoiding dependence on file order and export time.
      const fp=importHash(JSON.stringify([r.occurredAt,r.amountMinor,r.direction,merchant,from,target,note]));
      seen[fp]=(seen[fp]||0)+1;id='LEDGER_JSON:'+fp+':'+seen[fp];
    }
    table.records.push([new Date(r.occurredAt).toISOString(),target?'TRANSFER':r.direction,moneyText(r.amountMinor),merchant,note,
      target?'':category,from,target,id,r.excludeFromBudget?'是':'否',fx,evidence?JSON.stringify(evidence):'']);
  });
  return parseImport(table);
}
