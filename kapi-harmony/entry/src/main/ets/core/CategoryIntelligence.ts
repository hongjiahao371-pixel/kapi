import {familyEditable} from './Family';
import { Ledger, LedgerRecord, str, num } from './Ledger';
import { CATALOG } from './CategoryCatalog';
import { classify, productText, field } from './Categories';
import { availableIn } from './Finance';
export interface Condition {field:string;op:string;value:string;}
export interface Combination {version:number;conditions:Condition[];}
export interface Rule {id:string;ledgerId:string;kind:string;pattern:string;categoryId:string;createdAt:number;enabled:boolean;}
export interface Candidate {categoryId:string;reason:string;}
export interface Decision {categoryId:string|null;source:string;reason:string;candidates:Candidate[];needsReview:boolean;}
export interface Sample {id:string;merchant:string;categoryId:string;direction:string;occurredAt:number;amountMinor:number;identity?:string|null;}
export interface Learning {categoryId:string|null;source:string;reason:string;candidates:string[];disputed:boolean;}
export interface Control {ledger:string;direction:string;merchant:string;enabled:boolean;ignored:string[];}
function lex(a:string,b:string):number {return a===b?0:a<b?-1:1;}
function normalized(v:string):string {return v.trim().replace(/\s+/g,' ');}
export function merchantKey(value:string):string|null {const v=normalized(value);return !v||['加载中','正在加载','加载失败','未知商户','没读到商户','（没读到商户）','退款','收款','付款','支付成功','交易成功'].includes(v)||v.startsWith('转账')||v.startsWith('等待对方')||CATALOG.learningExcluded.includes(v.toLowerCase())?null:v;}
function valid(c:Combination):boolean {return !!c&&c.version===1&&Array.isArray(c.conditions)&&c.conditions.length>=1&&c.conditions.length<=4&&new Set(c.conditions.map((v:Condition)=>v.field)).size===c.conditions.length&&c.conditions.some((v:Condition)=>v.field!=='DIRECTION')&&c.conditions.every((v:Condition)=>{
 if(!v||typeof v.value!=='string'||!v.value.trim()||v.value.length>120)return false;
 if(v.field==='MERCHANT')return ['EXACT','CONTAINS'].includes(v.op);if(v.field==='PRODUCT')return v.op==='CONTAINS';if(v.field==='ACCOUNT')return v.op==='EXACT';if(v.field==='DIRECTION')return v.op==='EXACT'&&['EXPENSE','INCOME'].includes(v.value);return false;
});}
export function combination(pattern:string):Combination|null {if(pattern.length>2048)return null;try{const c=JSON.parse(pattern) as Combination;return valid(c)?c:null;}catch{return null;}}
export function encodeConditions(conditions:Condition[]):string {const c:Combination={version:1,conditions:conditions};if(!valid(c))throw new Error('请设置有效的组合条件');return JSON.stringify(c);}
export function conditions(r:Rule):Condition[]|null {if(typeof r.pattern!=='string'||!r.pattern.trim())return null;if(r.kind==='COMPOSITE')return combination(r.pattern)?.conditions||null;if(r.pattern.length>120)return null;if(r.kind==='MERCHANT')return [{field:'MERCHANT',op:'CONTAINS',value:r.pattern}];if(r.kind==='MERCHANT_EXACT')return [{field:'MERCHANT',op:'EXACT',value:r.pattern}];if(r.kind==='KEYWORD')return [{field:'PRODUCT',op:'CONTAINS',value:r.pattern}];return null;}
export function rules(l:Ledger,ledgerID:string):Rule[] {const out:Rule[]=[];l.active('category_rule').forEach((row:LedgerRecord)=>{try{const r=JSON.parse(str(row,'payload')) as Rule;if(r&&r.id===row.entity_id&&r.ledgerId===ledgerID&&typeof r.enabled==='boolean'&&conditions(r))out.push(r);}catch{}});return out;}
export function saveRule(l:Ledger,r:Rule):void {const c=conditions(r),cat=l.find('category',r.categoryId),book=l.find('ledger',r.ledgerId);if(!r.id||typeof r.enabled!=='boolean'||!Number.isSafeInteger(r.createdAt)||r.createdAt<0||!book||book.deleted||!c||!cat||cat.deleted||str(cat,'ledger_id')!==r.ledgerId||!c.every((v:Condition)=>{if(v.field==='DIRECTION')return v.value===str(cat,'kind');if(v.field==='ACCOUNT'){const a=l.find('account',v.value);return !!a&&!a.deleted&&availableIn(a,r.ledgerId);}return true;}))throw new Error('条件或分类无效，请重新核对');const previous=l.find('category_rule',r.id);if(previous){if(previous.deleted)throw new Error('规则已移除，请重新核对');const old=JSON.parse(str(previous,'payload')) as Rule;if(old.ledgerId!==r.ledgerId)throw new Error('规则不能移到另一账本');}l.edit('category_rule',r.id,{payload:JSON.stringify(r)});}
export function specificity(r:Rule):number[] {const c=(conditions(r)||[]).filter((v:Condition)=>v.field!=='DIRECTION');return [c.length,c.filter((v:Condition)=>v.op==='EXACT').length,c.reduce((n:number,v:Condition)=>n+v.value.length,0)];}
export function compareRules(a:Rule,b:Rule):number {const av=specificity(a),bv=specificity(b);for(let i=0;i<av.length;i++)if(av[i]!==bv[i])return bv[i]-av[i];return lex(a.id,b.id);}
function ruleReason(r:Rule):string {return r.kind==='COMPOSITE'?'你的组合规则':r.kind==='MERCHANT_EXACT'?'你的精确商户规则':'你的分类规则';}
export function matches(r:Rule,merchant:string,note:string,raw:string,direction:string,accountID:string,categoryKind:string):boolean {const c=conditions(r);if(categoryKind!==direction||!c)return false;const text=(raw||'商品说明：'+note).replace(/为您推荐[\s\S]*?(?=计入收支|开关|备注|账单分类|交易详情|商品说明|商品|支付时间|付款方式|$)/g,'');const lines=text.split('\n').map((v:string)=>v.trim()).filter((v:string)=>!!v);const structured=lines.some((line:string)=>CATALOG.labels.some((label:string)=>line===label||line.startsWith(label+' ')||line.startsWith(label+':')||line.startsWith(label+'：')));const product=productText(lines)||(structured?field(lines,'账单分类'):text);return c.every((v:Condition)=>{const value=v.field==='MERCHANT'?normalized(merchant):v.field==='PRODUCT'?product:v.field==='ACCOUNT'?accountID:direction;const expected=v.value.trim();if(!value)return false;return v.op==='EXACT'?(v.field==='MERCHANT'?value.toLowerCase()===expected.toLowerCase():value===expected):value.toLowerCase().includes(expected.toLowerCase());});}
export function learn(merchant:string,direction:string,input:Sample[]):Learning|null {
 const key=merchantKey(merchant);if(!key)return null;const groups:Record<string,Sample[]>={};
 input.filter((s:Sample)=>s.direction===direction&&merchantKey(s.merchant)===key&&!!s.categoryId&&Number.isSafeInteger(s.occurredAt)&&s.occurredAt>0&&Number.isSafeInteger(s.amountMinor)&&s.amountMinor>0).forEach((s:Sample)=>{const id=s.identity?.trim()||String(s.amountMinor)+':'+s.occurredAt;const groupKey='sample:'+id;if(!groups[groupKey])groups[groupKey]=[];groups[groupKey].push(s);});
 const unique=Object.values(groups).filter((g:Sample[])=>new Set(g.map((s:Sample)=>s.categoryId)).size===1).map((g:Sample[])=>g.slice().sort((a:Sample,b:Sample)=>lex(a.id,b.id))[0]).sort((a:Sample,b:Sample)=>b.occurredAt-a.occurredAt||lex(a.id,b.id));if(!unique.length)return null;
 const counts:Record<string,number>={};unique.forEach((s:Sample)=>{const id='cat:'+s.categoryId;counts[id]=(counts[id]||0)+1;});const ordered=Object.keys(counts).sort((a:string,b:string)=>counts[b]-counts[a]||lex(a,b));const candidates:string[]=[];unique.slice(0,3).map((s:Sample)=>s.categoryId).concat(ordered.map((s:string)=>s.slice(4))).forEach((id:string)=>{if(!candidates.includes(id)&&candidates.length<3)candidates.push(id);});
 const recent=unique.slice(0,3);if(recent.length===3&&recent.every((s:Sample)=>s.categoryId===recent[0].categoryId))return {categoryId:recent[0].categoryId,source:'RECENT_LEARNING',reason:'最近三笔人工归类一致',candidates:candidates,disputed:false};
 const top=ordered[0],historical=counts[top]>=3&&counts[top]*5>=unique.length*4?top.slice(4):null;
 if(historical&&unique[0].categoryId!==historical)return {categoryId:null,source:'LEARNING_REVIEW',reason:'近期人工归类发生变化，请核对',candidates:candidates,disputed:true};
 return {categoryId:historical,source:'HISTORY_LEARNING',reason:historical?'依据你的人工归类习惯':'人工归类还未形成稳定习惯',candidates:candidates,disputed:false};
}
export function samples(l:Ledger,ledgerID:string,controls:Control[]=[]):Sample[] {const cats=l.active('category');return l.transactions().filter((t:LedgerRecord)=>{const key=merchantKey(str(t,'merchant')),control=controls.find((c:Control)=>c.ledger===ledgerID&&c.direction===str(t,'direction')&&c.merchant===key);return familyEditable(l,t,l.familyMemberID)&&str(t,'source')==='MANUAL'&&str(t,'ledger_id')===ledgerID&&!str(t,'to_account_id')&&!str(t,'refund_of_id')&&!!key&&control?.enabled!==false&&!control?.ignored.includes(t.entity_id)&&cats.some((c:LedgerRecord)=>c.entity_id===str(t,'category_id')&&str(c,'ledger_id')===ledgerID&&str(c,'kind')===str(t,'direction'));}).map((t:LedgerRecord)=>({id:t.entity_id,merchant:merchantKey(str(t,'merchant'))||'',categoryId:str(t,'category_id'),direction:str(t,'direction'),occurredAt:num(t,'occurred_at'),amountMinor:num(t,'amount_minor'),identity:str(t,'shortcut_external_key')}));}
// These name groups mirror ImportCategoryHints. They affect suggestions only,
// never rewrite the user's saved paths, explicit rules or imported mappings.
const CATEGORY_ALIASES:string[][]=[
  ['餐饮','餐饮美食','餐饮食品','食品餐饮','饮食','餐饮支出'],
  ['交通','交通出行','行车交通'],['居住','住房','居家物业'],
  ['娱乐','休闲娱乐','文化休闲'],['医疗','医疗健康','医疗保健'],
  ['日用','生活日用','日常用品'],['通讯','通信','通讯网络'],
  ['教育','学习教育','学习办公'],['其他','其他支出'],
  ['正餐','快餐','餐费'],['数码','数码电器','电子数码'],
  ['过路费','通行费','高速费'],['停车','停车费'],
  ['咖啡茶饮','饮品','茶饮'],['软件服务','软件订阅'],
  ['工资','工资薪资','薪资'],['奖金','奖金收入']
];
function uniqueCategory(rows:LedgerRecord[],name:string):string {
  const exact=rows.filter((r:LedgerRecord)=>str(r,'name').trim().toLowerCase()===name.toLowerCase());
  if(exact.length)return exact.length===1?exact[0].entity_id:'';
  const aliases=CATEGORY_ALIASES.find((g:string[])=>g.includes(name));
  if(!aliases)return '';
  const matches=rows.filter((r:LedgerRecord)=>aliases.includes(str(r,'name').trim()));
  return matches.length===1?matches[0].entity_id:'';
}
function builtinCategory(cats:LedgerRecord[],path:string):string {
  if(!path)return '';
  const names=path.split('/');
  const parent=uniqueCategory(cats.filter((r:LedgerRecord)=>!str(r,'parent_id')),names[0]);
  if(!parent||!names[1])return parent;
  // An archived, absent or ambiguous child cannot identify a unique leaf.
  return uniqueCategory(cats.filter((r:LedgerRecord)=>str(r,'parent_id')===parent),names[1])||parent;
}
export function resolve(l:Ledger,merchant:string,note:string='',raw:string='',direction:string='EXPENSE',accountID:string='',ledgerID:string='L1',controls:Control[]=[]):Decision {
 const cats=l.active('category').filter((c:LedgerRecord)=>str(c,'ledger_id')===ledgerID&&str(c,'kind')===direction);
 const matching=rules(l,ledgerID).filter((r:Rule)=>r.enabled&&cats.some((c:LedgerRecord)=>c.entity_id===r.categoryId&&matches(r,merchant,note,raw,direction,accountID,str(c,'kind')))).sort(compareRules);
 if(matching.length){const best=matching[0],specific=specificity(best).join(','),choices:Candidate[]=[];matching.filter((r:Rule)=>specificity(r).join(',')===specific).forEach((r:Rule)=>{if(!choices.some((c:Candidate)=>c.categoryId===r.categoryId))choices.push({categoryId:r.categoryId,reason:ruleReason(r)});});if(choices.length>1)return {categoryId:null,source:'RULE_CONFLICT',reason:'多条同等具体的规则指向不同分类，请核对',candidates:choices.slice(0,3),needsReview:true};return {categoryId:best.categoryId,source:'USER_RULE',reason:ruleReason(best),candidates:choices,needsReview:false};}
 const learning=learn(merchant,direction,samples(l,ledgerID,controls));const builtin=classify(merchant,note,raw,direction),candidates:Candidate[]=[];
 function append(id:string,reason:string):void {if(id&&!candidates.some((c:Candidate)=>c.categoryId===id)&&candidates.length<3)candidates.push({categoryId:id,reason:reason});}
 function pathID(path:string):string {return builtinCategory(cats,path);}
 learning?.candidates.forEach((id:string)=>append(id,'你的人工归类记录'));const builtinID=pathID(builtin.path);if(builtinID)append(builtinID,'商品与商户信息');builtin.candidates.forEach((p:string)=>append(pathID(p),'商品内容候选'));
 if(builtin.personalCode&&learning?.categoryId)return {categoryId:null,source:'LEARNING_REVIEW',reason:'扫码收款人可能同名，请核对以往分类',candidates:candidates,needsReview:true};
 if(learning?.disputed)return {categoryId:null,source:'LEARNING_REVIEW',reason:learning.reason,candidates:candidates,needsReview:true};
 if(learning?.categoryId)return {categoryId:learning.categoryId,source:learning.source,reason:learning.reason,candidates:[{categoryId:learning.categoryId,reason:learning.reason}].concat(candidates.filter((c:Candidate)=>c.categoryId!==learning.categoryId)).slice(0,3),needsReview:false};
 if(builtinID)return {categoryId:builtinID,source:'BUILTIN',reason:builtin.reason,candidates:[{categoryId:builtinID,reason:builtin.reason}].concat(candidates.filter((c:Candidate)=>c.categoryId!==builtinID)).slice(0,3),needsReview:false};
 return {categoryId:null,source:'UNCLASSIFIED',reason:candidates.length?'用途不够明确，请核对候选分类':builtin.path?'没有唯一匹配的分类，请选择分类':builtin.reason,candidates:candidates,needsReview:true};
}

export interface MerchantHistory {ledger:string;merchant:string;direction:string;count:number;enabled:boolean;categoryId:string;reason:string;}
export function learningRows(l:Ledger,ledgerID:string,controls:Control[],query:string):MerchantHistory[]{
 const rows:Record<string,MerchantHistory>={},groups:Record<string,Sample[]>={};
 const term=query.trim().toLowerCase();
 // Keep disabled and reset merchants reachable even when no sample is eligible.
 for(const c of controls){
   if(c.ledger!==ledgerID||merchantKey(c.merchant)!==c.merchant||!c.merchant.toLowerCase().includes(term))continue;
   rows[c.direction+':'+c.merchant]={ledger:ledgerID,merchant:c.merchant,direction:c.direction,count:0,enabled:c.enabled,categoryId:'',reason:c.enabled?'等待新的人工归类':'已停用学习'};
 }
 for(const s of samples(l,ledgerID,controls)){
   if(!s.merchant.toLowerCase().includes(term))continue;
   const key=s.direction+':'+s.merchant;
   if(!groups[key])groups[key]=[];
   groups[key].push(s);
 }
 for(const key of Object.keys(groups)){
   const group=groups[key],first=group[0],result=learn(first.merchant,first.direction,group);
   rows[key]={ledger:ledgerID,merchant:first.merchant,direction:first.direction,count:group.length,enabled:true,categoryId:result?.categoryId||'',reason:result?.reason||'等待新的人工归类'};
 }
 return Object.values(rows).sort((a:MerchantHistory,b:MerchantHistory)=>b.count-a.count||lex(a.merchant,b.merchant));
}
export function toggleMerchantLearning(l:Ledger,ledgerID:string,controls:Control[],selected:MerchantHistory):Control[]{
 const key=merchantKey(selected.merchant);
 if(!key||selected.ledger!==ledgerID)throw new Error('账本或商户已变化，请重新选择');
 const current=learningRows(l,ledgerID,controls,key).find((v:MerchantHistory)=>v.merchant===key&&v.direction===selected.direction);
 if(!current||current.enabled!==selected.enabled||current.count!==selected.count)throw new Error('学习记录已变化，请重新核对');
 const existing=controls.find((v:Control)=>v.ledger===ledgerID&&v.direction===selected.direction&&v.merchant===key);
 const next:Control={ledger:ledgerID,direction:selected.direction,merchant:key,enabled:!current.enabled,ignored:existing?.ignored.slice()||[]};
 return controls.filter((v:Control)=>v!==existing).concat([next]);
}
export function resetLearning(l:Ledger,ledgerID:string,controls:Control[],selected:MerchantHistory):Control[]{
 if(selected.ledger!==ledgerID||!selected.enabled)throw new Error('学习记录已变化，请重新核对');
 const key=merchantKey(selected.merchant);
 const ids=samples(l,ledgerID,controls).filter((s:Sample)=>s.merchant===key&&s.direction===selected.direction).map((s:Sample)=>s.id);
 if(!key||!ids.length||ids.length!==selected.count)throw new Error('学习记录已变化，请重新核对');
 const existing=controls.find((v:Control)=>v.ledger===ledgerID&&v.direction===selected.direction&&v.merchant===key);
 const next:Control={ledger:ledgerID,direction:selected.direction,merchant:key,enabled:true,ignored:(existing?.ignored||[]).concat(ids)};
 return controls.filter((v:Control)=>v!==existing).concat([next]);
}
export function readLearningControls(raw:string,ledgerID:string):Control[]{
 const controls=JSON.parse(raw) as Control[];
 if(!Array.isArray(controls)||controls.some((v:Control)=>!v||v.ledger!==ledgerID||typeof v.enabled!=='boolean'||typeof v.merchant!=='string'||!['INCOME','EXPENSE'].includes(v.direction)||!Array.isArray(v.ignored)||!v.ignored.every((id:string)=>typeof id==='string')))throw new Error('学习设置异常，已保留原设置');
 return controls;
}
export function editRule(l:Ledger,r:Rule,previous:string):void{
 const row=l.find('category_rule',r.id);
 if(previous?(!row||row.deleted||JSON.stringify(JSON.parse(str(row,'payload')) as Rule)!==previous):!!row)throw new Error('规则已变化，请重新选择');
 saveRule(l,r);
}
