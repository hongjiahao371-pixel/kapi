import { familyEditable } from './Family';
import { parseConversion } from './AmountTools';
// Same wire representation as Android, iOS and kapi-sync. Money is integer cents.
export type Scalar = string | number | boolean | null;
export interface Stamp { l: number; d: string; }
export interface LedgerRecord {
  entity: string; entity_id: string; values: Record<string, Scalar>;
  fv: Record<string, Stamp>; del_fv: Stamp; deleted: boolean; lamport: number;
}
export interface Change {
  change_id: string; entity: string; entity_id: string; op: string;
  data: Record<string, Scalar>; fv: Record<string, Stamp>; lamport: number; origin: string;
}
// A local alias keeps original image identity independent of the payment's
// primary order number and any subsequent human corrections.
export interface ImageAlias {digest:string;txn:string;}
export interface LedgerState {
  schema: number; origin: string; clock: number; cursor: number;
  rows: LedgerRecord[]; pending: Change[]; local_history?:string; local_images?:ImageAlias[];
}
export interface Draft {
  id: string; amount: string; direction: string; merchant: string; note: string;
  occurredAt: number; categoryID: string; accountID: string; ledgerID: string;
  externalKey: string; evidenceKey?:string; currencyConversionJson?:string; currencyReviewRequired?:boolean;
}
export interface Totals { expense: number; income: number; balance: number; count: number; }
export function parseMoney(text: string): number {
  const s = text.trim();
  if (!/^[0-9]{1,9}(\.[0-9]{1,2})?$/.test(s)) throw new Error('金额须大于零，最多两位小数');
  const parts = s.split('.');
  const cents = Number(parts[0]) * 100 + Number((parts[1] || '').padEnd(2, '0'));
  if (!Number.isSafeInteger(cents) || cents <= 0) throw new Error('金额无效');
  return cents;
}
export function moneyText(cents: number): string {
  if (!Number.isSafeInteger(cents)) throw new Error('金额超出精度范围');
  const n = Math.abs(cents);
  return (cents < 0 ? '-' : '') + Math.floor(n / 100) + '.' + String(n % 100).padStart(2, '0');
}
export function str(row: LedgerRecord, field: string): string {
  // Legacy NAS snapshots predate ledger_id. Resolve the default inside this
  // space only, after merging. Never stamp, enqueue or persist inferred values.
  const value=row.values[field];
  if(field==='ledger_id'&&value===undefined&&
    (row.entity==='txn'||row.entity==='category'||row.entity==='account')&&
    (!row.deleted||Object.keys(row.values).length>0))return 'L1';
  return typeof value === 'string' ? value : '';
}
export function num(row: LedgerRecord, field: string): number {
  return typeof row.values[field] === 'number' ? row.values[field] as number : 0;
}
// Branch names survive OCR dropping a bracket. Never strip the branch itself,
// numbers, masking symbols or meaningful operators in a merchant's name.
export function receiptMerchantIdentity(value:string):string {
  const name=value.replace(/\s/g,'');
  const compact=name.replace(/[()（）]/g,'');
  return compact.length>=3&&/[\u3400-\u9fff]/.test(compact)?compact:name;
}
// Only for comparisons. Older screenshots paid by card fell back to ALIPAY
// even for a WeChat order with a dated 28-digit number. Never rewrite stored IDs.
export function paymentComparisonKey(key:string):string {
  const normalized=canonicalPaymentKey(key);
  const legacy=normalized.match(/^ALIPAY_TXN:(4[25]\d{8}(20\d{2})(\d{2})(\d{2})\d{10})$/);
  if(!legacy)return normalized;
  const date=new Date(Number(legacy[2]),Number(legacy[3])-1,Number(legacy[4]));
  if(date.getFullYear()!==Number(legacy[2])||date.getMonth()+1!==Number(legacy[3])||date.getDate()!==Number(legacy[4]))return normalized;
  return 'WECHAT_TXN:'+legacy[1];
}
export function canonicalPaymentKey(key:string):string { return key.trim().replace(/^WECHAT:/,'WECHAT_TXN:').replace(/^ALIPAY:/,'ALIPAY_TXN:'); }
export function distinctWalletPayments(a:string,b:string):boolean {const left=paymentComparisonKey(a),right=paymentComparisonKey(b);return left!==right&&/^(?:WECHAT_TXN|ALIPAY_TXN):/.test(left)&&/^(?:WECHAT_TXN|ALIPAY_TXN):/.test(right);}
/** A receipt fingerprint never overrides two explicit, different wallet transaction numbers. */
export function sameCaptureEvidence(leftKey:string,leftEvidence:string,rightKey:string,rightEvidence:string):boolean {
  if(!leftEvidence||leftEvidence!==rightEvidence)return false;
  const a=paymentComparisonKey(leftKey),b=paymentComparisonKey(rightKey);
  return !distinctWalletPayments(a,b);
}
export function accountInScope(row:LedgerRecord,ledger:string):boolean {
 if(row.deleted)return false;
 const raw=str(row,'ledger_scope_json');if(!raw)return true;
 try{const ids=JSON.parse(raw) as string[];return Array.isArray(ids)&&ids.every((id:string)=>typeof id==='string')&&(!ids.length||ids.includes(ledger));}catch{return false;}
}
export function accountAvailable(row:LedgerRecord,ledger:string):boolean {return row.values['hidden']!==true&&accountInScope(row,ledger);}
export function compare(a: Stamp, b: Stamp): number {
  return a.l === b.l ? (a.d === b.d ? 0 : a.d > b.d ? 1 : -1) : a.l > b.l ? 1 : -1;
}
function emptyRecord(entity: string, id: string): LedgerRecord {
  return { entity: entity, entity_id: id, values: {}, fv: {}, del_fv: {l:0,d:''}, deleted:false, lamport:0 };
}
function validateFields(values:Record<string,Scalar>):void {
  if(!values||typeof values!=='object'||Array.isArray(values))throw new Error('账本字段格式无效');
  Object.keys(values).forEach((key:string)=>{const v=values[key];if(['__proto__','prototype','constructor'].includes(key)||!key)throw new Error('账本字段名称无效');if(v!==null&&!['string','number','boolean'].includes(typeof v))throw new Error('账本字段格式无效');if(typeof v==='number'&&!Number.isSafeInteger(v))throw new Error('账本数字超出安全精度');});
}
export function validateRecord(row: LedgerRecord): void {
  if(!row||typeof row.entity!=='string'||!row.entity||typeof row.entity_id!=='string'||!row.entity_id||!row.fv||typeof row.fv!=='object'||Array.isArray(row.fv)||!row.del_fv||typeof row.deleted!=='boolean')throw new Error('账本数据格式无效，保留原数据');
  validateFields(row.values);
  if(!Number.isSafeInteger(row.lamport)||row.lamport<0)throw new Error('账本版本超出安全范围');
  const stamps=Object.values(row.fv).concat([row.del_fv]);
  if(Object.keys(row.fv).some((key:string)=>['__proto__','prototype','constructor'].includes(key))||stamps.some((v:Stamp)=>!v||!Number.isSafeInteger(v.l)||v.l<0||v.l>row.lamport||typeof v.d!=='string'))throw new Error('账本版本超出安全范围');
}

function recompute(row: LedgerRecord): void {
  let content: Stamp = {l:0,d:''};
  Object.values(row.fv).forEach((s: Stamp) => { if (compare(s, content) > 0) content = s; });
  row.deleted = compare(row.del_fv, content) > 0;
  row.lamport = Math.max(row.del_fv.l, content.l);
}
export function mergeRecord(a: LedgerRecord, b: LedgerRecord): LedgerRecord {
  validateRecord(a);validateRecord(b);if(a.entity!==b.entity||a.entity_id!==b.entity_id)throw new Error('同步记录身份不一致');
  const out = JSON.parse(JSON.stringify(a)) as LedgerRecord;
  Object.keys(b.values).forEach((key: string) => {
    const incoming = b.fv[key] || { l: b.lamport, d: '' };
    if (compare(incoming, out.fv[key] || {l:0,d:''}) > 0) { out.values[key] = b.values[key]; out.fv[key] = incoming; }
  });
  if (compare(b.del_fv, out.del_fv) > 0) out.del_fv = b.del_fv;
  recompute(out);
  return out;
}
interface PayloadCondition {field:string;op:string;value:string;}
interface PayloadCombination {version:number;conditions:PayloadCondition[];}
function remapPayload(entity:string,text:string,mapping:Record<string,string>):string {
  if(!['investment_trade','investment_dividend','investment_repo','budget','category_rule'].includes(entity))return text;
  const p=JSON.parse(text) as Record<string,Scalar>;
  const keys=['investment_trade','investment_dividend'].includes(entity)?['account_id']:entity==='investment_repo'?['accountId']:['ledgerId','categoryId'];
  const types=['investment_trade','investment_dividend','investment_repo'].includes(entity)?['account']:['ledger','category'];
  keys.forEach((key:string,i:number)=>{const v=p[key];if(typeof v==='string'&&mapping[types[i]+':'+v])p[key]=mapping[types[i]+':'+v];});
  if(entity==='category_rule'&&p['kind']==='COMPOSITE'&&typeof p['pattern']==='string'){const c=JSON.parse(p['pattern'] as string) as PayloadCombination;if(!Array.isArray(c.conditions))throw new Error('分类组合规则格式无效');c.conditions.forEach((v:PayloadCondition)=>{if(v.field==='ACCOUNT'&&mapping['account:'+v.value])v.value=mapping['account:'+v.value];});p['pattern']=JSON.stringify(c);}
  return JSON.stringify(p);
}
export class Ledger {
  state: LedgerState;
  familyMemberID:string='';
  private makeID: () => string;
  constructor(origin: string, makeID: () => string, restored?: LedgerState) {
    this.makeID = makeID;
    this.state = restored || {schema:1,origin:origin,clock:0,cursor:0,rows:[],pending:[]};
    if (this.state.schema !== 1 || !Array.isArray(this.state.rows) || !Array.isArray(this.state.pending) ||
      !Number.isSafeInteger(this.state.clock) || this.state.clock<0 || !Number.isSafeInteger(this.state.cursor) || this.state.cursor<0 || typeof this.state.origin!=='string' || !this.state.origin) throw new Error('账本版本或格式无效');
    if(this.state.local_history!==undefined&&(typeof this.state.local_history!=='string'||this.state.local_history.length>20*1024*1024))throw new Error('本地导入历史格式无效');
    if(this.state.local_images!==undefined&&(!Array.isArray(this.state.local_images)||this.state.local_images.length>2048||
      this.state.local_images.some((a:ImageAlias)=>!a||typeof a.digest!=='string'||!/^[a-f0-9]{64}$/.test(a.digest)||
        typeof a.txn!=='string'||!a.txn||a.txn.length>256)))throw new Error('本机截图索引无效');
    this.state.rows.forEach(validateRecord);
    const identities=this.state.rows.map((r:LedgerRecord)=>JSON.stringify([r.entity,r.entity_id]));if(new Set(identities).size!==identities.length)throw new Error('账本包含重复身份');
    this.state.pending.forEach((c:Change)=>{if(!c||!c.change_id||!c.entity||!c.entity_id||!['upsert','delete'].includes(c.op)||!Number.isSafeInteger(c.lamport)||c.lamport<0||typeof c.origin!=='string'||!c.origin)throw new Error('待同步数据无效');validateFields(c.data);this.state.clock=Math.max(this.state.clock,c.lamport);});
    this.state.rows.forEach((r:LedgerRecord)=>{this.state.clock=Math.max(this.state.clock,r.lamport);});
  }
  pictureRows(digest:string):LedgerRecord[] {
    if(!/^[a-f0-9]{64}$/.test(digest))throw new Error('截图标识无效，请重新选择');
    const alias=this.state.local_images?.find((a:ImageAlias)=>a.digest===digest);
    return this.state.rows.filter((r:LedgerRecord)=>r.entity==='txn'&&!r.deleted&&
      (str(r,'shortcut_external_key')==='SCREENSHOT:'+digest||r.entity_id===alias?.txn));
  }
  recordedPicture(digest:string):boolean {return this.pictureRows(digest).length>0;}
  rememberPicture(digest:string,id:string):void {
    const row=this.find('txn',id);
    if(!row||row.deleted||!id||id.length>256||!/^[a-f0-9]{64}$/.test(digest))throw new Error('请重新核对截图');
    if(str(row,'shortcut_external_key')==='SCREENSHOT:'+digest)return;
    const list=(this.state.local_images||[]).filter((a:ImageAlias)=>a.digest!==digest);
    list.push({digest:digest,txn:id});
    this.state.local_images=list.slice(-2048);
  }
  clone(): Ledger { const copy=new Ledger(this.state.origin, this.makeID, JSON.parse(JSON.stringify(this.state)) as LedgerState);copy.familyMemberID=this.familyMemberID;return copy; }
  accountAvailable(row:LedgerRecord,ledger:string):boolean {return accountAvailable(row,ledger);}
  active(entity: string): LedgerRecord[] { return this.state.rows.filter((r: LedgerRecord) => r.entity === entity && !r.deleted); }
  transactions(): LedgerRecord[] { return this.active('txn').sort((a: LedgerRecord, b: LedgerRecord) => num(b,'occurred_at')-num(a,'occurred_at')); }
  find(entity: string, id: string): LedgerRecord | undefined { return this.state.rows.find((r: LedgerRecord) => r.entity===entity && r.entity_id===id); }
  name(entity: string, id: string): string {
    const r = this.find(entity,id);
    if (!r || r.deleted) return '';
    if (str(r,'name')) return str(r,'name');
    try { const p = JSON.parse(str(r,'payload')) as Record<string, Scalar>; return typeof p['name']==='string' ? p['name'] as string : ''; } catch { return ''; }
  }
  edit(entity: string, id: string, fields: Record<string, Scalar>, deletion: boolean = false, force:boolean=false): void {
    if(!entity||!id)throw new Error('记录身份无效');validateFields(fields);
    if(this.familyMemberID&&entity==='txn'){
      const existing=this.find(entity,id);
      if(existing&&!familyEditable(this,existing,this.familyMemberID))throw new Error('这笔家庭账单由其他成员记录，仅记录者可以修改、删除或恢复');
      const ownFields:Record<string,Scalar>={};
      Object.keys(fields).forEach((key:string)=>{if(!['family_created_by','family_created_name','family_updated_by'].includes(key))ownFields[key]=fields[key];});
      fields=ownFields;
    }
    if (!Number.isSafeInteger(this.state.clock+1)) throw new Error('账本版本已达安全上限');
    const row = this.find(entity,id) || emptyRecord(entity,id);
    const changed: Record<string, Scalar> = {};
    Object.keys(fields).forEach((key: string) => { if (force||row.deleted||row.values[key]!==fields[key]) changed[key]=fields[key]; });
    if (!deletion && Object.keys(changed).length===0) return;
    const stamp: Stamp = {l:++this.state.clock,d:this.state.origin};
    const fv: Record<string, Stamp> = {};
    if (deletion) row.del_fv=stamp;
    else Object.keys(changed).forEach((key: string) => {row.values[key]=changed[key];row.fv[key]=stamp;fv[key]=stamp;});
    recompute(row);
    if (!this.find(entity,id)) this.state.rows.push(row);
    this.state.pending.push({change_id:this.makeID(),entity:entity,entity_id:id,op:deletion?'delete':'upsert',data:changed,fv:fv,lamport:stamp.l,origin:this.state.origin});
  }
  seed(paths: string[], incomePaths: string[]): void {
    if (this.state.rows.length) return;
    this.edit('ledger','L1',{payload:JSON.stringify({id:'L1',name:'日常',createdAt:0})});
    this.edit('account','harmony-cash-'+this.makeID(),{ledger_id:'L1',name:'现金',kind:'CASH',currency:'CNY',balance_minor:0,sort_order:0});
    ['EXPENSE','INCOME'].forEach((direction: string) => {
      const parents: Record<string,string> = {};
      const source = direction==='EXPENSE'?paths:incomePaths;
      source.forEach((path: string, index: number) => {
        const parts=path.split('/');
        if (!parents[parts[0]]) {
          parents[parts[0]]='harmony-category-'+this.makeID();
          this.edit('category',parents[parts[0]],{ledger_id:'L1',name:parts[0],icon:null,parent_id:null,kind:direction,sort_order:index});
        }
        if (parts[1]) this.edit('category','harmony-category-'+this.makeID(),{ledger_id:'L1',name:parts[1],icon:null,parent_id:parents[parts[0]],kind:direction,sort_order:index});
      });
    });
  }
  categoryPath(row: LedgerRecord): string {
    const parent = str(row,'parent_id');
    const root=parent?this.find('category',parent):undefined;
    return root&&str(root,'ledger_id')===str(row,'ledger_id') ? this.name('category',parent)+'/'+str(row,'name') : str(row,'name');
  }
  save(draft: Draft, allowSimilar: boolean = false): void {
    const cents=parseMoney(draft.amount);
    if (!['EXPENSE','INCOME'].includes(draft.direction) || !Number.isSafeInteger(draft.occurredAt) || draft.occurredAt<=0 ||
      draft.merchant.length>160 || draft.note.length>2000 || !this.find('ledger',draft.ledgerID) || this.find('ledger',draft.ledgerID)?.deleted)
      throw new Error('请核对时间、商户和账本');
    const existing=this.find('txn',draft.id),account=this.find('account',draft.accountID);
    if(existing)this.checkRefundEdit(existing,draft.direction,cents,draft.occurredAt,draft.ledgerID);
    const previousCurrency=existing?str(existing,'currency_conversion_json'):'';
    const conversion=draft.currencyConversionJson===undefined?previousCurrency:draft.currencyConversionJson;
    if(draft.currencyReviewRequired&&!conversion)throw new Error('请先核对币种和人民币金额');
    if(conversion)parseConversion(conversion,cents);
    const sameAccount=!!existing&&!existing.deleted&&str(existing,'account_id')===draft.accountID;
    if (!account || !(sameAccount?accountInScope(account,draft.ledgerID):accountAvailable(account,draft.ledgerID)) || (str(account,'currency') && str(account,'currency')!=='CNY')) throw new Error('请选择有效的人民币账户');
    if (draft.categoryID) {
      const cat=this.find('category',draft.categoryID);
      if (!cat || cat.deleted || str(cat,'kind')!==draft.direction || str(cat,'ledger_id')!==draft.ledgerID) throw new Error('请选择有效分类');
    }
    const key=paymentComparisonKey(existing?str(existing,'shortcut_external_key')||draft.externalKey:draft.externalKey);
    const evidence=existing?str(existing,'capture_evidence_key')||draft.evidenceKey||'':draft.evidenceKey||'';
    if(evidence&&!/^[0-9a-f]{64}$/.test(evidence))throw new Error('截图交易依据无效，请重新核对');
    // Editing the category/account of an existing pair of intentionally similar
    // bills cannot create a duplicate. Still reject strong payment ID conflicts.
    const identityUnchanged=existing&&!existing.deleted&&str(existing,'ledger_id')===draft.ledgerID&&
      str(existing,'direction')===draft.direction&&str(existing,'merchant')===draft.merchant.trim()&&
      num(existing,'amount_minor')===cents&&num(existing,'occurred_at')===draft.occurredAt;
    const same=this.transactions().find((r: LedgerRecord) => r.entity_id!==draft.id && str(r,'direction')===draft.direction &&
      ((key && paymentComparisonKey(str(r,'shortcut_external_key'))===key) ||
      sameCaptureEvidence(key,evidence,str(r,'shortcut_external_key'),str(r,'capture_evidence_key'))||
      (!allowSimilar && !identityUnchanged && !distinctWalletPayments(key,str(r,'shortcut_external_key')) && str(r,'ledger_id')===draft.ledgerID && draft.merchant && num(r,'amount_minor')===cents && ((str(r,'merchant')===draft.merchant && Math.abs(num(r,'occurred_at')-draft.occurredAt)<=60000)||
        (!!evidence && !!str(r,'capture_evidence_key') && num(r,'occurred_at')===draft.occurredAt &&
         receiptMerchantIdentity(str(r,'merchant'))===receiptMerchantIdentity(draft.merchant))))));
    if (same) throw new Error('发现已有交易，请核对后再保存');
    const fields: Record<string,Scalar> = {ledger_id:draft.ledgerID,amount_minor:cents,direction:draft.direction,account_id:draft.accountID,category_id:draft.categoryID||null,occurred_at:draft.occurredAt,merchant:draft.merchant.trim(),note:draft.note};
    if(conversion!==previousCurrency)fields['currency_conversion_json']=conversion||null;
    if (!this.find('txn',draft.id)) {
      fields['to_account_id']=null;fields['refund_of_id']=null;fields['tags_json']='[]';fields['source']='MANUAL';fields['confidence']='1.0';fields['shortcut_external_key']=canonicalPaymentKey(draft.externalKey);
      if(evidence)fields['capture_evidence_key']=evidence;
    }
    this.edit('txn',draft.id,fields);
  }
  private checkRefundEdit(row:LedgerRecord,direction:string,amount:number,time:number,book:string):void{
    const linked=str(row,'refund_of_id');
    const id=linked||row.entity_id;
    const others=this.state.rows.filter((r:LedgerRecord)=>r.entity==='txn'&&!r.deleted&&r.entity_id!==row.entity_id&&str(r,'refund_of_id')===id);
    if(!linked&&!others.length)return;
    const origin=linked?this.find('txn',linked):row;
    if(!origin||(linked&&(origin.deleted||str(origin,'direction')!=='EXPENSE'||!!str(origin,'to_account_id')))||direction!==(linked?'INCOME':'EXPENSE')||str(origin,'ledger_id')!==book)throw new Error('请先核对原消费和退款关联');
    const start=linked?num(origin,'occurred_at'):time;
    const limit=linked?num(origin,'amount_minor'):amount;
    const total=others.reduce((n:number,r:LedgerRecord)=>n+num(r,'amount_minor'),linked?amount:0);
    if(!Number.isSafeInteger(total)||total>limit||(linked&&time<start)||others.some((r:LedgerRecord)=>num(r,'occurred_at')<start))throw new Error('退款不能早于原消费或超过原金额');
  }
  restore(id:string):void {this.restoreEntity('txn',id);}
  restoreEntity(entity:string,id:string):void {
    const r=this.find(entity,id);if(!r||!r.deleted)return;
    if(entity==='txn')this.checkRefundEdit(r,str(r,'direction'),num(r,'amount_minor'),num(r,'occurred_at'),str(r,'ledger_id'));
    if(entity==='txn'){const key=paymentComparisonKey(str(r,'shortcut_external_key'));if(key&&this.transactions().some((v:LedgerRecord)=>v.entity_id!==id&&paymentComparisonKey(str(v,'shortcut_external_key'))===key&&str(v,'direction')===str(r,'direction')))throw new Error('已有同一交易，请先核对后恢复');}
    if(entity==='txn'){const evidence=str(r,'capture_evidence_key');if(evidence&&this.transactions().some((v:LedgerRecord)=>v.entity_id!==id&&sameCaptureEvidence(str(r,'shortcut_external_key'),evidence,str(v,'shortcut_external_key'),str(v,'capture_evidence_key'))&&str(v,'direction')===str(r,'direction')))throw new Error('已有同一截图交易，请核对后恢复');}
    if(!Object.keys(r.values).length)throw new Error('此删除记录没有可恢复内容');
    this.edit(entity,id,JSON.parse(JSON.stringify(r.values)) as Record<string,Scalar>,false,true);
  }
  ingest(rows:LedgerRecord[],cursor:number):void {
    if(!Number.isSafeInteger(cursor)||cursor<0)throw new Error('同步游标无效');
    rows.forEach(validateRecord);
    let next=this.state.rows.slice(),clock=this.state.clock;
    rows.forEach((remote:LedgerRecord)=>{const old=next.find((r:LedgerRecord)=>r.entity===remote.entity&&r.entity_id===remote.entity_id);const merged=mergeRecord(old||emptyRecord(remote.entity,remote.entity_id),remote);next=next.filter((r:LedgerRecord)=>r.entity!==remote.entity||r.entity_id!==remote.entity_id);next.push(merged);clock=Math.max(clock,merged.lamport);});
    this.state.rows=next;this.state.clock=clock;this.state.cursor=cursor;
  }
  // Commit a network snapshot without discarding edits made while the request was in flight.
  acceptSync(result:Ledger,baseline:Ledger):void {
    if(this.state.origin!==baseline.state.origin||this.state.cursor!==baseline.state.cursor)throw new Error('同步期间连接或账本已变化，请重新同步');
    const prior=new Set(baseline.state.pending.map((c:Change)=>c.change_id));
    const concurrent=this.state.pending.filter((c:Change)=>!prior.has(c.change_id));
    if(result.state.origin!==baseline.state.origin){if(concurrent.length||this.state.clock!==baseline.state.clock)throw new Error('配对期间账本已修改，本机数据已保留，请重新配对');const history=this.state.local_history;this.state=result.clone().state;this.state.local_history=history;return;}
    if(result.state.cursor<baseline.state.cursor)throw new Error('同步结果已过期，请重试');
    const work=result.clone();work.state.clock=Math.max(work.state.clock,this.state.clock);
    concurrent.forEach((c:Change)=>work.edit(c.entity,c.entity_id,JSON.parse(JSON.stringify(c.data)) as Record<string,Scalar>,c.op==='delete',true));
    work.assertNoRemoteDuplicates();work.state.local_history=this.state.local_history;work.state.local_images=this.state.local_images?.slice();this.state=work.state;
  }
  bind(deviceID:string,authoritative:LedgerRecord[]):void {const work=this.clone();work.bindInPlace(deviceID,authoritative);this.state=work.state;}
  private bindInPlace(deviceID:string, authoritative:LedgerRecord[]):void {
    if(!deviceID)throw new Error('设备身份无效');
    const mapping:Record<string,string>={};
    const temp=new Ledger(deviceID,this.makeID);
    temp.ingest(authoritative,0);
    const starters=this.state.pending.filter((c:Change)=>['ledger','account','category'].includes(c.entity)).map((c:Change)=>c.entity+':'+c.entity_id);
    const localRows=this.state.rows.slice();
    localRows.filter((r:LedgerRecord)=>starters.includes(r.entity+':'+r.entity_id)).forEach((local:LedgerRecord)=>{
      // A legacy account can be global or restricted to specific books. Do not
      // resolve a starter to a hidden, incompatible or ambiguous namesake.
      const candidates=temp.state.rows.filter((remote:LedgerRecord)=>!remote.deleted&&remote.entity===local.entity&&
        (local.entity==='ledger' ? remote.entity_id===local.entity_id :
          str(remote,'ledger_id')===str(local,'ledger_id') && str(remote,'kind')===str(local,'kind') &&
          (local.entity==='category'?temp.categoryPath(remote)===this.categoryPath(local):
            str(remote,'name')===str(local,'name')&&accountAvailable(remote,str(local,'ledger_id'))&&
            (str(remote,'currency')||'CNY')===(str(local,'currency')||'CNY'))));
      if(candidates.length===1)mapping[local.entity+':'+local.entity_id]=candidates[0].entity_id;
    });
    // A downloaded copy of the same external payment preserves authoritative manual edits.
    localRows.filter((r:LedgerRecord)=>r.entity==='txn'&&!!str(r,'shortcut_external_key')).forEach((local:LedgerRecord)=>{
      const remote=temp.state.rows.find((r:LedgerRecord)=>r.entity==='txn'&&!r.deleted&&(paymentComparisonKey(str(r,'shortcut_external_key'))===paymentComparisonKey(str(local,'shortcut_external_key'))||sameCaptureEvidence(str(local,'shortcut_external_key'),str(local,'capture_evidence_key'),str(r,'shortcut_external_key'),str(r,'capture_evidence_key')))&&str(r,'direction')===str(local,'direction'));
      if(remote)mapping['txn:'+local.entity_id]=remote.entity_id;
    });
    if(this.state.local_images)this.state.local_images=this.state.local_images.map((a:ImageAlias):ImageAlias=>{
      return {digest:a.digest,txn:mapping['txn:'+a.txn]||a.txn};
    });
    const queued=this.state.pending.filter((c:Change)=>!mapping[c.entity+':'+c.entity_id]);
    this.state.rows=this.state.rows.filter((r:LedgerRecord)=>!mapping[r.entity+':'+r.entity_id]);
    this.state.origin=deviceID;this.state.pending=[];
    this.ingest(authoritative,0);
    queued.forEach((c:Change)=>{
      const fields=JSON.parse(JSON.stringify(c.data)) as Record<string,Scalar>;
      const keys=['account_id','to_account_id','category_id','parent_id','ledger_id','refund_of_id'];
      const entities=['account','account','category','category','ledger','txn'];
      keys.forEach((key:string,i:number)=>{const old=fields[key];if(typeof old==='string'&&mapping[entities[i]+':'+old])fields[key]=mapping[entities[i]+':'+old];});
      if(typeof fields['payload']==='string')fields['payload']=remapPayload(c.entity,fields['payload'] as string,mapping);
      if(typeof fields['ledger_scope_json']==='string'){const scopes=JSON.parse(fields['ledger_scope_json'] as string) as string[];fields['ledger_scope_json']=JSON.stringify(scopes.map((id:string)=>mapping['ledger:'+id]||id));}
      this.edit(c.entity,c.entity_id,fields,c.op==='delete',true);
    });
  }
  assertNoRemoteDuplicates():void {
    const ids=this.state.pending.filter((c:Change)=>c.entity==='txn'&&!!c.data['shortcut_external_key']).map((c:Change)=>c.entity_id);
    for(const id of ids){
      const local=this.find('txn',id);if(!local||local.deleted)continue;
      const key=paymentComparisonKey(str(local,'shortcut_external_key'));
      if(this.transactions().some((r:LedgerRecord)=>r.entity_id!==id&&(paymentComparisonKey(str(r,'shortcut_external_key'))===key||sameCaptureEvidence(str(local,'shortcut_external_key'),str(local,'capture_evidence_key'),str(r,'shortcut_external_key'),str(r,'capture_evidence_key')))&&str(r,'direction')===str(local,'direction')))throw new Error('NAS 已有同一交易，请先核对重复账单');
    }
  }
  isRefund(row:LedgerRecord):boolean {
    const originalID=str(row,'refund_of_id');if(!originalID)return false;
    const original=this.find('txn',originalID);
    if(!original||str(row,'ledger_id')!==str(original,'ledger_id'))return false;
    return !row.deleted&&str(row,'direction')==='INCOME'&&!str(row,'to_account_id')&&!!original&&!original.deleted&&str(original,'direction')==='EXPENSE'&&!str(original,'to_account_id');
  }
  totals(rows: LedgerRecord[]): Totals {
    let expense=0;let income=0;let count=0;
    rows.forEach((r:LedgerRecord)=>{
      const dir=str(r,'direction');if (r.deleted || str(r,'to_account_id') || !['EXPENSE','INCOME'].includes(dir)) return;
      const cents=num(r,'amount_minor');if(!Number.isSafeInteger(cents)||cents<0)throw new Error('统计金额无效');
      if (dir==='EXPENSE') expense+=cents;
      else if (this.isRefund(r)) expense-=cents;
      else income+=cents;
      if(!Number.isSafeInteger(expense)||!Number.isSafeInteger(income))throw new Error('统计金额超出安全精度');
      count++;
    });
    if (!Number.isSafeInteger(expense)||!Number.isSafeInteger(income)||!Number.isSafeInteger(income-expense)) throw new Error('统计金额超出安全精度');
    return {expense:expense,income:income,balance:income-expense,count:count};
  }
}
