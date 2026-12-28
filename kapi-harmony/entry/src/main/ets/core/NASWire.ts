import { Change, LedgerRecord, Scalar, validateRecord } from './Ledger';

// NAS 0.6 stores field values as sent. Android writes JSON tokens inside strings,
// whereas HarmonyOS stores native scalars. Keep the conversion at the network boundary.
const integerKeys:string[]=['amount_minor','occurred_at','balance_minor','balance_as_of','sort_order'];
const flagKeys:string[]=['hidden','include_net_assets','exclude_from_budget'];
const nullableKeys:string[]=['parent_id','category_id','account_id','to_account_id','refund_of_id','ledger_id',
  'shortcut_external_key','time_evidence_json','currency_conversion_json','balance_as_of','balance_minor',
  'merchant','note','tags_json','icon','color','confidence'];

function readValue(key:string,input:Scalar):Scalar {
  if(typeof input!=='string')return input;
  if(input==='null'&&nullableKeys.includes(key))return null;
  if(integerKeys.includes(key)){
    if(!/^-?(0|[1-9]\d*)$/.test(input)||!Number.isSafeInteger(Number(input)))throw new Error('NAS 金额、时间或排序值无效，本机账本已保留');
    return Number(input);
  }
  if(flagKeys.includes(key)&&(input==='true'||input==='false'))return input==='true';
  if(input.startsWith('"')&&input.endsWith('"')){
    try{
      const value=JSON.parse(input) as string;
      if(typeof value==='string')return value;
    }catch{ /* Native text can include literal quotation marks. */ }
  }
  return input;
}

export function decodeNASRecord(row:LedgerRecord):LedgerRecord {
  validateRecord(row);
  const values:Record<string,Scalar>={};
  Object.keys(row.values).forEach((key:string)=>{values[key]=readValue(key,row.values[key]);});
  const result:LedgerRecord={entity:row.entity,entity_id:row.entity_id,values:values,fv:row.fv,del_fv:row.del_fv,
    deleted:row.deleted,lamport:row.lamport};
  validateRecord(result);
  return result;
}

interface LedgerHeader { id?:string; }
function ledgerPayload(id:string,raw:string):string {
  const doc=JSON.parse(raw) as LedgerHeader;
  if(!doc||typeof doc!=='object'||Array.isArray(doc)||(doc.id!==undefined&&doc.id!==id))throw new Error('待同步账本标识不一致，请核对后重试');
  if(doc.id===id)return raw;
  // Include pre-upgrade default ledgers still queued on an unpaired device.
  doc.id=id;
  return JSON.stringify(doc);
}

export function encodeNASChange(change:Change):Change {
  const data:Record<string,Scalar>={};
  Object.keys(change.data).forEach((key:string)=>{
    const v=change.data[key];
    if(v===null)data[key]='null';
    else if(key==='payload'&&change.entity==='ledger'&&typeof v==='string')data[key]=ledgerPayload(change.entity_id,v);
    else if(typeof v==='string'&&(v==='null'||v.startsWith('"')))data[key]=JSON.stringify(v);
    else data[key]=v;
  });
  return {change_id:change.change_id,entity:change.entity,entity_id:change.entity_id,op:change.op,
    data:data,fv:change.fv,lamport:change.lamport,origin:change.origin};
}
