import { Ledger } from './Ledger';
import { OCRLine } from './OCRLayout';
import { parseBrokerHoldings } from './BrokerHoldings';
import { Trade, decimalText, decimalProductMinor, signedMoney, safe, saveTrade, trades } from './Finance';
export interface HoldingCandidate {unitCost?:string;market?:string;currentPrice?:string;availableQuantity?:string;importable?:boolean;name:string;code:string;quantity:string;costMinor:number|null;marketValueMinor:number|null;profitMinor:number|null;basis:string;warnings:string[];}
export interface FundEntry {code:string;name:string;type:string;}
export interface FundCatalog {source:string;updatedAt:string;entries:FundEntry[];}
export interface FundMatch {automatic:FundEntry|null;choices:FundEntry[];message:string;}
const FIELDS=['持有份额','持仓份额','基金份额','确认份额','持有份数','份额','份数','成本单价','成本净值','平均成本价','持仓均价','持仓成本','持有成本','成本金额','持仓本金','持有金额','持仓金额','参考市值','持仓市值','当前市值','浮动盈亏','持仓盈亏','持有收益','累计收益','收益率','单位净值','最新净值'];
function fundName(s:string):boolean {return s.length>3&&/基金|混合|债券|指数|股票|ETF|联接|QDII|货币/i.test(s)&&!FIELDS.some((f:string)=>s.startsWith(f))&&!s.startsWith('基金代码')&&!s.startsWith('基金编号')&&s!=='基金名称'&&!['我的基金','基金持仓','基金详情','持仓详情','基金资产','全部基金','基金收益','持有基金','基金市场','指数基金'].includes(s)&&!s.includes('份额');}
function rawValues(block:string[],labels:string[]):string[] {const values:string[]=[];block.forEach((line:string,i:number)=>{const label=labels.slice().sort((a:string,b:string)=>b.length-a.length).find((v:string)=>line.startsWith(v));if(!label)return;let tail=line.slice(label.length).replace(/^[ :：¥￥]*/,'').replace(/^[(（](?:元|份|股)[)）]\s*/,'');if(!tail)tail=(block[i+1]||'').trim();tail=tail.replace(/^[¥￥]\s*/,'').replace(/\s*(?:元|份|股)$/,'');if(/^[+-]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,8})?$/.test(tail))values.push(tail.replace(/,/g,''));});return values;}
function readValue(block:string[],labels:string[]):string|null {const values=rawValues(block,labels);return new Set(values).size===1?values[0]:null;}
function money(s:string|null):number|null {if(s===null)return null;try{return signedMoney(s);}catch{return null;}}
export function parseHoldings(text:string,lines:OCRLine[]=[]):HoldingCandidate[] {
 if(text.length>100000||lines.length>3000)throw new Error('截图文字过多，请分批选择');
 const normalized=text.normalize('NFKC').replace(/[−－]/g,'-');
 const page=(normalized+'\n'+lines.map((l:OCRLine)=>l.text).join('\n')).normalize('NFKC').replace(/\s+/g,'');
 if(/(?:币种:?|市值\(?|成本\(?)(?:USD|HKD|EUR|美元|港元|欧元)|(?:USD|HKD|EUR|\$)\d/i.test(page))throw new Error('目前只支持人民币持仓，请核对币种');
 // Missing OCR headers are common on compressed trade lists. Navigation tabs alone are inconclusive.
 const tradeColumns=[/成交时间|成交日期/,/成交均价|成交价格|成交价/,/成交数量|成交量|成交股数/,/成交金额|成交额/].filter((r:RegExp)=>r.test(page)).length;
 const tradeList=/当日成交|今日成交|历史成交|成交明细|成交记录/.test(page);
 const timedTrade=/(买入|卖出)/.test(page)&&/\d{1,2}:\d{2}:\d{2}/.test(page);
 if(tradeColumns>=3||tradeColumns>=2&&(tradeList||timedTrade||/成交时间|成交日期/.test(page))||tradeList&&timedTrade&&!/持仓\/?可用/.test(page))
   throw new Error('这张是成交明细，不是当前持仓。成交量不能当持仓数量，请切到券商「持仓」页；成交记录请按买入、卖出分别登记。');
 if(/清仓日期|清仓时间|清仓盈亏|清仓收益|清仓均价/.test(page))throw new Error('这是已清仓记录，请切到券商「持仓」页');
 if(/^\s*已清仓(?:股票|证券|记录)?\s*(?:\n|$)/.test(normalized))return [];
 const broker=parseBrokerHoldings(lines);if(broker!==null)return broker;
 // A damaged or coordinate-free broker table must not turn ETF names into fund entries.
 if(/已清仓|持仓股|持仓[∕⁄|\\/]?可用|成本[∕⁄|\\/]?现价/.test(page)||tradeList&&tradeColumns>0)return [];
 const rows=normalized.split('\n').map((s:string)=>s.trim()).filter((s:string)=>!!s);if(rows.length>3000)throw new Error('截图文字过多，请分批选择');const starts:number[]=[];rows.forEach((s:string,i:number)=>{if(fundName(s))starts.push(i);});if(starts.length>20)throw new Error('一张截图最多识别 20 只基金');if(!starts.length)starts.push(0);const out:HoldingCandidate[]=[];
 starts.forEach((start:number,index:number)=>{const block=rows.slice(start,starts[index+1]||rows.length),joined=block.join('\n'),name=(block.find(fundName)||'').replace(/^基金名称\s*[:：]?\s*/,'');const codes=Array.from(joined.matchAll(/(?:基金代码|基金编号|代码)\s*[:：]?\s*(\d{6})(?!\d)/g)).map((m:RegExpMatchArray)=>m[1]);const code=new Set(codes).size===1?codes[0]:'';const rawUnits=readValue(block,['持有份额','持仓份额','基金份额','确认份额','持有份数','份额','份数']);let quantity='';try{if(rawUnits)quantity=decimalText(rawUnits);}catch{}
  const explicit=money(readValue(block,['持仓成本','持有成本','成本金额','持仓本金'])),unit=readValue(block,['成本单价','成本净值','平均成本价','持仓均价']),current=money(readValue(block,['持有金额','持仓金额','参考市值','持仓市值','当前市值'])),profit=money(readValue(block,['浮动盈亏','持仓盈亏','持有收益']));let derived:number|null=null;try{if(unit&&quantity)derived=decimalProductMinor(unit,quantity);}catch{}
  // Market value minus current floating profit is only a reviewable estimate, never NAV or cumulative profit.
  let estimate:number|null=null;if(current!==null&&profit!==null&&current>=0){try{const v=safe(current-profit);if(v>=0)estimate=v;}catch{}}
  let cost=explicit!==null&&explicit>=0?explicit:derived!==null?derived:estimate,basis=explicit!==null&&explicit>=0?'截图持仓成本':derived!==null?'截图成本单价 × 份额':estimate!==null?'估算：持仓市值 − 持仓收益':'成本信息不足，请手动填写';
  if(new Set(rawValues(block,['持仓成本','持有成本','成本金额','持仓本金'])).size>1){cost=null;basis='成本字段不一致，请核对后填写';}if(explicit!==null&&explicit<0){cost=null;basis='成本不可为负，请核对';}if(explicit!==null&&derived!==null&&Math.abs(explicit-derived)>Math.max(2,explicit/10000)){cost=null;basis='成本字段不一致，请核对后填写';}
  const warnings:string[]=[];if(!code)warnings.push('未识别唯一六位代码，请补齐');if(!quantity||quantity==='0')warnings.push('缺少实际持仓份额，请补齐；金额不能当份额');if(cost===null)warnings.push('成本信息不足或冲突，请核对');if(basis.startsWith('估算'))warnings.push('估算仅适用于当前持仓浮动盈亏，不包含已卖出收益或分红');if(/[.…]/.test(name))warnings.push('名称可能被截断，请确认完整名称及 A/C 份额类别');if(name||code||quantity||current!==null||cost!==null)out.push({name:name,code:code,unitCost:unit||undefined,quantity:quantity,costMinor:cost,marketValueMinor:current,profitMinor:profit,basis:basis,warnings:warnings});
 });return out;
}
function normalizeName(s:string):string {return s.normalize('NFKC').replace(/贏/g,'赢').replace(/聯/g,'联').replace(/債/g,'债').replace(/華/g,'华').replace(/國/g,'国').toUpperCase().replace(/[\s（）()·・._…\-]/g,'');}
function rankName(s:string):string {return normalizeName(s).replace(/科创板/g,'科创').replace(/发起式|发起|上证|中证|主题|混合|股票/g,'');}
function shareClass(s:string):string {const key=normalizeName(s);if(/(?:QDII|ETF|LOF)$/.test(key))return '';return /([A-EIHRY])(?:类)?$/.exec(key)?.[1]||'';}
function distance(a:string,b:string):number {let prior:number[]=[];for(let j=0;j<=b.length;j++)prior.push(j);for(let i=0;i<a.length;i++){const next:number[]=[i+1];for(let j=0;j<b.length;j++)next.push(Math.min(next[j]+1,prior[j+1]+1,prior[j]+(a[i]===b[j]?0:1)));prior=next;}return prior[b.length];}
interface ScoredFund {entry:FundEntry;score:number;}
export function matchFund(catalog:FundCatalog,name:string,code:string=''):FundMatch {const key=normalizeName(name),rank=rankName(name),truncated=/…|\.\.|\.$/.test(name);if(key.length<5||key.length>100)return {automatic:null,choices:[],message:'名称信息不足，请补充名称或代码'};const entries=catalog.entries.filter((e:FundEntry)=>/^\d{6}$/.test(e.code)&&!!e.name&&!/美元|港元|欧元/.test(e.name));const exact=entries.filter((e:FundEntry)=>normalizeName(e.name)===key);if(!truncated&&exact.length===1&&(!code||code===exact[0].code))return {automatic:exact[0],choices:exact,message:'完整名称唯一匹配'};if(rank.length<5)return {automatic:null,choices:[],message:'名称信息不足，请补充名称或代码'};const share=shareClass(name),scored:ScoredFund[]=[];entries.forEach((e:FundEntry)=>{if(share&&shareClass(e.name)!==share)return;const other=rankName(e.name);if(distance(rank.slice(0,4),other.slice(0,4))>2||key.includes('QDII')&&!normalizeName(e.name).includes('QDII'))return;const compared=truncated?other.slice(0,rank.length):other,score=truncated&&other.startsWith(rank)?97:100-Math.floor(distance(rank,compared)*100/Math.max(rank.length,compared.length));if(score>=55)scored.push({entry:e,score:score});});scored.sort((a:ScoredFund,b:ScoredFund)=>b.score-a.score||a.entry.code.localeCompare(b.entry.code));const threshold=Math.max(60,(scored[0]?.score||0)-12),choices=scored.slice(0,5).filter((s:ScoredFund)=>s.score>=threshold).map((s:ScoredFund)=>s.entry);return {automatic:null,choices:choices,message:!choices.length?'没有可靠候选，请手动填写':truncated?'名称被截断，请确认完整名称及 A/C 份额类别':'近似匹配，请选择确认；已有代码也需核对'};}
export function saveOpening(l:Ledger,id:string,accountID:string,c:HoldingCandidate,at:number,market:string=''):void {market=market||c.market||'FUND';if(market==='EXCHANGE')throw new Error('请确认股票或 ETF 的沪市/深市市场');if(c.importable===false)throw new Error('已清仓记录不能作为期初持仓');if(c.costMinor===null)throw new Error('请核对并填写持仓成本');if(trades(l,accountID).some((t:Trade)=>t.instrument_code===c.code&&t.market===market&&t.id!==id))throw new Error('该账户已有相同资产，请勿重复导入期初持仓');const t:Trade={id:id,account_id:accountID,instrument_code:c.code,name:c.name,market:market,currency:'CNY',action:'OPENING',quantity:c.quantity,cash_minor:c.costMinor,fee_minor:0,occurred_at:at,cost_note:c.basis};saveTrade(l,t);}
