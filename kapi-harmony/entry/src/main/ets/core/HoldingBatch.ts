import { HoldingCandidate } from './Holdings';
import { decimalProductMinor, decimalText, signedMoney, safe } from './Finance';
import { moneyText } from './Ledger';
import { codeMarket } from './ExchangeInstrument';
export interface HoldingSource {index:number;candidates:HoldingCandidate[];}
export interface HoldingBatchItem {source:number;candidate:HoldingCandidate;}
export interface HoldingGroup {id:number;items:HoldingBatchItem[];requiresChoice:boolean;nameOnly:boolean;}
export function exchangeMarket(code:string):string {return codeMarket(code);}
export function investmentSection(symbol:string):string {const [m,c]=symbol.split(':');if(m==='FUND')return '场外基金';if(m==='SH'&&/^(60|68)\d{4}$/.test(c)||m==='SZ'&&/^(00|30)\d{4}$/.test(c))return '股票';if(m==='SH'&&/^(51|52|53|56|58)\d{4}$/.test(c)||m==='SZ'&&/^159\d{3}$/.test(c))return 'ETF';return '其他证券';}
function name(c:HoldingCandidate):string{return c.name.normalize('NFKC').replace(/\s/g,'').toUpperCase();}
function kind(c:HoldingCandidate):string{return !c.market||c.market==='FUND'?'FUND':'EXCHANGE';}
function identity(c:HoldingCandidate):string {if(!/^\d{6}$/.test(c.code))return '';if(kind(c)==='FUND')return 'FUND:'+c.code;const market=exchangeMarket(c.code);return market&&['EXCHANGE',market].includes(c.market||'')?market+':'+c.code:'';}
function snapshot(c:HoldingCandidate):string {const dec=(s:string|undefined):string=>{try{return s?decimalText(s):'';}catch{return s||'';}};return JSON.stringify([dec(c.quantity),c.costMinor,c.marketValueMinor,c.profitMinor,dec(c.currentPrice),dec(c.availableQuantity),c.importable]);}
export function holdingGroups(sources:HoldingSource[]):HoldingGroup[]{
 if(sources.length>10||new Set(sources.map(s=>s.index)).size!==sources.length||sources.some(s=>!Number.isInteger(s.index)||s.index<1||s.candidates.length>20)||sources.reduce((n,s)=>n+s.candidates.length,0)>200)throw new Error('每批最多10张、每图最多20项持仓');
 const items:HoldingBatchItem[]=sources.flatMap(s=>s.candidates.map(c=>({source:s.index,candidate:c}))),grouped:Record<string,HoldingBatchItem[]>={};
 items.forEach((item,i)=>{const c=item.candidate,matching=Array.from(new Set(items.filter(v=>kind(v.candidate)===kind(c)&&name(v.candidate)===name(c)).map(v=>identity(v.candidate)).filter(Boolean)));const key=identity(c)?'code:'+identity(c):!name(c)?'row:'+i:matching.length===1?'code:'+matching[0]:'name:'+kind(c)+':'+name(c);(grouped[key]||(grouped[key]=[])).push(item);});
 return Object.values(grouped).map((rows,i)=>({id:i,items:rows,requiresChoice:rows.length>1&&(rows.some(v=>!identity(v.candidate))||new Set(rows.map(v=>snapshot(v.candidate))).size>1),nameOnly:rows.some(v=>!identity(v.candidate))}));
}
export function resolveHoldingGroups(groups:HoldingGroup[],choices:Record<string,number>):HoldingCandidate[]{
 const result:HoldingCandidate[]=[];groups.forEach(g=>{const choice=g.requiresChoice?choices[String(g.id)]:0;if(choice===undefined||!(Number.isInteger(choice)&&(choice>=0&&choice<g.items.length||choice===-1&&g.nameOnly)))throw new Error('请确认 '+g.items[0].candidate.name+' 的重复或冲突截图');const selected=choice===-1?g.items:[g.items[choice]];selected.forEach(item=>{const c=JSON.parse(JSON.stringify(item.candidate)) as HoldingCandidate;c.warnings=Array.from(new Set((g.requiresChoice?c.warnings:g.items.flatMap(v=>v.candidate.warnings)).concat(['来源：截图'+(choice===-1?item.source:Array.from(new Set(g.items.map(v=>v.source))).join('、'))],g.items.length>1&&choice!==-1?['已选用一份快照，不累加数量或成本']:[])));result.push(c);});});if(result.length>20)throw new Error('一批最多保存20项持仓，请分批核对');return result;
}
export function impliedCost(value:number|null,profit:number|null):number|null {if(value===null||profit===null||!Number.isSafeInteger(value)||!Number.isSafeInteger(profit)||value<0||value>99999999999)return null;const n=value-profit;return Number.isSafeInteger(n)&&n>=0&&n<=99999999999?n:null;}
export function costNeedsReview(cost:number|null,value:number|null,profit:number|null):boolean {if(value===null||profit===null)return false;const implied=impliedCost(value,profit);return implied===null||cost===null||!Number.isSafeInteger(cost)||cost<0||cost>99999999999||Math.abs(implied-cost)>2;}
export interface CostReview {costMinor:number;note:string;}
export function resolveCost(base:number,value:number|null,profit:number|null,choice:string,fee:number,basis:string):CostReview {
 if(![base,fee].every(n=>Number.isSafeInteger(n)&&n>=0&&n<=99999999999)||!['KEEP','BROKER'].includes(choice))throw new Error('请确认费用与成本口径');if(choice==='BROKER'&&fee!==0)throw new Error('券商盈亏口径已含差额，不能再次加费用');const implied=impliedCost(value,profit);if(choice==='BROKER'&&implied===null)throw new Error('券商口径成本无效，请手动核对');const total=choice==='BROKER'?implied!:safe(base+fee);if(total>99999999999)throw new Error('含费用成本超出范围');return {costMinor:total,note:[basis,'核对前成本 ¥'+moneyText(base),value===null?'':'截图市值 ¥'+moneyText(value),profit===null?'':'券商显示盈亏 ¥'+moneyText(profit),implied===null?'':'券商口径成本 ¥'+moneyText(implied)+'；差额 ¥'+moneyText(implied-base)+'（非自动认定手续费）',choice==='BROKER'?'用户确认采用券商盈亏口径，差额已含，不另加手续费':fee?'用户确认另加尚未计入的费用 ¥'+moneyText(fee)+'，仅含入期初成本一次':'用户确认保留填写成本，不另加费用','最终期初成本 ¥'+moneyText(total)+'；不改现金余额'].filter(Boolean).join('；')};
}

export function holdingSelectionReady(rows:HoldingCandidate[],selected:number[],choices:string[]):boolean {
 return reviewedHoldingSelectionReady(rows,selected,choices,[]);
}
export function reviewedHoldingSelectionReady(rows:HoldingCandidate[],selected:number[],choices:string[],fees:string[]):boolean {
 const indices=Array.from(new Set(selected)),seen=new Set<string>();
 if(!indices.length||indices.length>20)return false;
 return indices.every((i:number)=>{
  const h=rows[i];
  if(!Number.isInteger(i)||!h||h.importable===false||!h.name.trim()||h.name.length>120||h.costMinor===null)return false;
  const symbol=identity(h);
  if(!symbol||h.market==='EXCHANGE'||seen.has(symbol))return false;
  seen.add(symbol);
  try{
   if(decimalText(h.quantity)==='0'||(kind(h)==='EXCHANGE'&&!Number.isInteger(Number(h.quantity))))return false;
   resolveCost(h.costMinor,h.marketValueMinor,h.profitMinor,choices[i],signedMoney(fees[i]||'0'),h.basis);
   return true;
  }catch{return false;}
 });
}

// A snapshot's market value and profit refer only to the number of shares in that snapshot.
export function changeHoldingQuantity(row:HoldingCandidate,quantity:string):HoldingCandidate {
 const updated:HoldingCandidate={...row,quantity:quantity,marketValueMinor:null,profitMinor:null,costMinor:null,availableQuantity:'',
   basis:'份额已修改，请核对总成本。原市值和盈亏不再适用'};
 if(row.unitCost&&quantity){
  try{
   updated.costMinor=decimalProductMinor(row.unitCost,quantity);
   updated.basis='截图成本价 '+row.unitCost+' × 修正持仓 '+quantity+'，请重新确认';
  }catch{}
 }
 return updated;
}
export function costPreview(h:HoldingCandidate,choice:string,fee:string):string{
 const inferred=impliedCost(h.marketValueMinor,h.profitMinor);
 const basis=inferred===null?'':'券商口径 ¥'+moneyText(inferred)+(h.costMinor===null?'':' · 差额 ¥'+moneyText(inferred-h.costMinor))+'\n';
 if(h.costMinor===null)return basis+'请填写总成本或核对券商口径';
 if(!choice)return basis+'请选择成本口径，差额不会自动计入手续费';
 try{
  const cost=resolveCost(h.costMinor,h.marketValueMinor,h.profitMinor,choice,signedMoney(fee||'0'),h.basis).costMinor;
  return basis+'期初成本 ¥'+moneyText(cost)+(h.marketValueMinor===null?'':' · 按截图市值浮盈亏 ¥'+moneyText(h.marketValueMinor-cost));
 }catch(e){return basis+(e as Error).message;}
}
