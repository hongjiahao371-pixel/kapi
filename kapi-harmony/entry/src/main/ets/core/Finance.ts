import { InvestmentDividend, dividends, validateDividends, dividendEarned, dividendPaid, dividendPending, dividendCash } from './Dividends';
import { Ledger, LedgerRecord, str, num, parseMoney } from './Ledger';
export interface AccountKind {code:string;name:string;}
export const ACCOUNT_KINDS:AccountKind[]=[{code:'CASH',name:'现金'},{code:'DEBIT',name:'储蓄卡'},{code:'CREDIT',name:'信用账户'},{code:'NETWORK',name:'网络账户'},{code:'INVESTMENT',name:'投资账户'},{code:'STORED',name:'储值卡'},{code:'VIRTUAL',name:'虚拟账户'},{code:'LOAN',name:'借贷账户'}];
export interface Trade {id:string;account_id:string;instrument_code:string;name:string;market:string;currency:string;action:string;quantity:string;cash_minor:number;fee_minor:number;occurred_at:number;cost_note?:string;}
export interface Quote {symbol:string;price?:string;date?:string;source:string;fetched_at:number;error?:string;}
export interface Position {symbol:string;name:string;currency:string;quantity:number;quantityText:string;costMinor:number;realizedMinor:number;cashDeltaMinor:number;valueMinor:number|null;unrealizedMinor:number|null;quote?:Quote;receivableDividendMinor:number;paidDividendMinor:number;totalReturnMinor:number|null;dividendQuotePending:boolean;}
export interface AccountValue {cashMinor:number|null;holdingsMinor:number;knownHoldingsMinor:number;missingQuotes:number;totalMinor:number|null;receivableMinor:number;unreconciledDividendMinor:number;}
export function safe(n:number):number {if(!Number.isSafeInteger(n))throw new Error('金额超出安全精度');return n;}
// Decimal integers stay as strings, including intermediate products. No binary floating point rounding.
function clean(s:string):string {return s.replace(/^0+(?=\d)/,'');}
function cmp(a:string,b:string):number {a=clean(a);b=clean(b);return a.length===b.length?(a===b?0:a>b?1:-1):a.length>b.length?1:-1;}
function add(a:string,b:string):string {let out='',carry=0;for(let i=a.length-1,j=b.length-1;i>=0||j>=0||carry;i--,j--){const n=(i>=0?Number(a[i]):0)+(j>=0?Number(b[j]):0)+carry;out=String(n%10)+out;carry=Math.floor(n/10);}return clean(out);}
function sub(a:string,b:string):string {if(cmp(a,b)<0)throw new Error('十进制计算下溢');let out='',borrow=0;for(let i=a.length-1,j=b.length-1;i>=0;i--,j--){let n=Number(a[i])-(j>=0?Number(b[j]):0)-borrow;borrow=n<0?1:0;if(n<0)n+=10;out=String(n)+out;}return clean(out);}
function mul(a:string,b:string):string {let total='0';for(let i=b.length-1;i>=0;i--){let line='0';for(let j=0;j<Number(b[i]);j++)line=add(line,a);total=add(total,line+'0'.repeat(b.length-1-i));}return clean(total);}
function divideRounded(a:string,b:string):string {if(b==='0')throw new Error('不能除以零');let rem='0',out='';for(let i=0;i<a.length;i++){rem=clean(rem+a[i]);let d=0;while(cmp(rem,b)>=0){rem=sub(rem,b);d++;}out+=String(d);}return clean(cmp(add(rem,rem),b)>=0?add(clean(out),'1'):out);}
function units(raw:string):string {if(typeof raw!=='string'||!/^\d{1,11}(\.\d{1,8})?$/.test(raw))throw new Error('请输入有效份额或价格，最多八位小数');const p=raw.split('.'),v=clean(p[0]+(p[1]||'').padEnd(8,'0'));if(cmp(v,'9999999999900000000')>0)throw new Error('份额或价格超出范围');return v;}
function unitsText(s:string):string {const v=s.padStart(9,'0');return (v.slice(0,-8)+'.'+v.slice(-8)).replace(/\.?0+$/,'')||'0';}
export function decimalText(raw:string):string {return unitsText(units(raw));}
export function decimal(raw:string):number {return Number(decimalText(raw));}
export function decimalProductMinor(a:string,b:string):number {return safe(Number(divideRounded(mul(units(a),units(b)),'100000000000000')));}
export function dividendProductMinor(a:string,b:string):number {const fixed=(s:string):string=>{if(!/^\d{1,11}(\.\d{1,10})?$/.test(s))throw new Error('分红份额或每份金额无效');const p=s.split('.');return clean(p[0]+(p[1]||'').padEnd(10,'0'));};return safe(Number(divideRounded(mul(fixed(a),fixed(b)),'1000000000000000000')));}
export function perTen(raw:string):string {if(!/^\d{1,6}(\.\d{1,8})?$/.test(raw))throw new Error('每十份分红无效');const p=raw.split('.'),digits=(p[0]+(p[1]||'')).padStart((p[1]||'').length+2,'0');const decimal=(p[1]||'').length+1;return (clean(digits.slice(0,-decimal))+'.'+digits.slice(-decimal)).replace(/\.?0+$/,'');}
export function percentageChange(current:number,previous:number):string {if(!Number.isSafeInteger(current)||!Number.isSafeInteger(previous)||previous<=0)return '暂无可比数据';const negative=current<previous,value=divideRounded(mul(String(Math.abs(safe(current-previous))),'1000'),String(previous));const n=Number(value);return (negative?'-':n>0?'+':'')+Math.floor(n/10)+'.'+String(n%10)+'%';}
export function signedMoney(raw:string):number {const s=raw.trim();if(!/^[+-]?\d{1,9}(\.\d{1,2})?$/.test(s))throw new Error('金额格式无效，最多两位小数');const v=s.replace(/^[+-]/,''),p=v.split('.');return safe((s.startsWith('-')?-1:1)*(Number(p[0])*100+Number((p[1]||'').padEnd(2,'0'))));}
export function trades(l:Ledger,account:string=''):Trade[] {return l.active('investment_trade').map((r:LedgerRecord)=>{const t=JSON.parse(str(r,'payload')) as Trade;if(t.id!==r.entity_id)throw new Error('投资交易身份无效');validateTrade(t);return t;}).filter((t:Trade)=>!account||t.account_id===account);}
export function quotes(l:Ledger):Quote[] {return l.active('investment_quote').map((r:LedgerRecord)=>{const q=JSON.parse(str(r,'payload')) as Quote;if(!q||q.symbol!==r.entity_id||!validSymbol(q.symbol))throw new Error('投资行情身份无效');return q;});}
export function validateTrade(t:Trade):void {
 if(!t||!t.id||!t.account_id||!/^\d{6}$/.test(t.instrument_code)||!['FUND','SH','SZ'].includes(t.market)||t.currency!=='CNY'||typeof t.name!=='string'||!t.name.trim()||t.name.length>120||!Number.isSafeInteger(t.occurred_at)||t.occurred_at<=0)throw new Error('请核对账户、六位代码、名称和日期');
 const q=units(t.quantity);safe(t.cash_minor);safe(t.fee_minor);if(t.cash_minor<0||t.fee_minor<0||t.cash_minor>99999999999||t.fee_minor>99999999999)throw new Error('金额和费用超出范围');
 if(['BUY','SELL'].includes(t.action)){if(q==='0'||t.cash_minor<=0||(t.action==='SELL'&&t.fee_minor>t.cash_minor))throw new Error('买卖需要实际成交金额与份额');}
 else if(t.action==='OPENING'){if(q==='0'||t.fee_minor!==0)throw new Error('期初持仓需要实际份额及核对后的成本');}
 else if(t.action==='DIVIDEND'){if(q!=='0'||t.cash_minor<=0||t.fee_minor>t.cash_minor)throw new Error('现金分红只填写金额');}
 else if(t.action==='SPLIT'){if(q==='0'||t.cash_minor!==0||t.fee_minor!==0)throw new Error('拆分只填写新增份额');}
 else throw new Error('投资操作无效');
}
export function positions(events:Trade[],prices:Quote[]=[],income:InvestmentDividend[]=[],now:number=Date.now()):Position[] {
 validateDividends(income,events);
 const ids:string[]=[];events.forEach((t:Trade)=>{validateTrade(t);if(ids.includes(t.id))throw new Error('投资交易标识重复');ids.push(t.id);});
 const accounts=Array.from(new Set(events.map((t:Trade)=>t.account_id)));if(accounts.length>1)throw new Error('请按投资账户分别计算持仓');
 const symbols=Array.from(new Set(events.map((t:Trade)=>t.market+':'+t.instrument_code))).sort();
 return symbols.map((symbol:string)=>{
  let q='0',cost=0,realized=0,cash=0,name='',paidDividends=0;
  const ordered=events.filter((t:Trade)=>t.market+':'+t.instrument_code===symbol).sort((a:Trade,b:Trade)=>a.occurred_at-b.occurred_at||(a.id===b.id?0:a.id<b.id?-1:1));
  const openings=ordered.filter((t:Trade)=>t.action==='OPENING');if(openings.length>1||(openings.length===1&&ordered[0].action!=='OPENING'))throw new Error('期初持仓只能在该资产交易之前导入一次');
  ordered.forEach((t:Trade)=>{
   const u=units(t.quantity);name=t.name;
   if(t.action==='BUY'||t.action==='OPENING'){q=add(q,u);cost=safe(cost+t.cash_minor+t.fee_minor);if(t.action==='BUY')cash=safe(cash-t.cash_minor-t.fee_minor);}
   else if(t.action==='SELL'){if(cmp(u,q)>0)throw new Error('卖出份额超过当时持仓');const removed=u===q?cost:safe(Number(divideRounded(mul(String(cost),u),q)));q=sub(q,u);cost-=removed;realized=safe(realized+t.cash_minor-t.fee_minor-removed);cash=safe(cash+t.cash_minor-t.fee_minor);}
   else if(t.action==='DIVIDEND'){if(q==='0')throw new Error('没有持仓时不能记录分红');realized=safe(realized+t.cash_minor-t.fee_minor);cash=safe(cash+t.cash_minor-t.fee_minor);paidDividends=safe(paidDividends+t.cash_minor-t.fee_minor);}
   else {if(q==='0')throw new Error('没有持仓时不能拆分');q=add(q,u);}
   if(cmp(q,'9999999999900000000')>0)throw new Error('份额超出范围');
  });
  const quote=prices.filter((p:Quote)=>p.symbol===symbol&&validQuote(p,now)).sort((a:Quote,b:Quote)=>(b.date||'').localeCompare(a.date||'')||b.fetched_at-a.fetched_at)[0];
  const relevant=income.filter(d=>d.account_id===events[0]?.account_id&&d.market+':'+d.instrument_code===symbol);let pending=0,pendingReturn=0;relevant.forEach(d=>{pending=safe(pending+dividendPending(d,now));if(!d.included_in_opening){pendingReturn=safe(pendingReturn+dividendPending(d,now));const received=dividendCash(d,now);realized=safe(realized+received);paidDividends=safe(paidDividends+received);}});
  const text=unitsText(q),value=quote?.price?decimalProductMinor(text,quote.price):null;const quotePending=text!=='0'&&relevant.some(d=>dividendEarned(d,now)&&(quote?.date||'')<d.ex_date);const gain=text==='0'?0:value===null?null:safe(value-cost);
  return {symbol:symbol,name:name,currency:'CNY',quantity:Number(text),quantityText:text,costMinor:cost,realizedMinor:realized,cashDeltaMinor:cash,valueMinor:value,unrealizedMinor:value===null?null:safe(value-cost),quote:quote,receivableDividendMinor:pending,paidDividendMinor:paidDividends,totalReturnMinor:quotePending||gain===null?null:safe(gain+realized+pendingReturn),dividendQuotePending:quotePending};
 });
}
export function saveTrade(l:Ledger,t:Trade):void {
 validateTrade(t);
 const a=l.find('account',t.account_id);
 if(!a||a.deleted||str(a,'kind')!=='INVESTMENT'||str(a,'currency')!=='CNY')throw new Error('请选择有效人民币投资账户');
 const all=trades(l),prior=all.find((x:Trade)=>x.id===t.id);
 if(prior&&prior.account_id!==t.account_id)throw new Error('已有投资交易不能更换账户');
 // An unchanged edit can reorder JSON fields or normalize the share display.
 if(prior&&prior.instrument_code===t.instrument_code&&prior.market===t.market&&prior.name===t.name&&prior.action===t.action&&
   decimalText(prior.quantity)===decimalText(t.quantity)&&prior.cash_minor===t.cash_minor&&prior.fee_minor===t.fee_minor&&
   prior.occurred_at===t.occurred_at&&(prior.cost_note||'')===(t.cost_note||''))return;
 positions(all.filter((x:Trade)=>x.account_id===t.account_id&&x.id!==t.id).concat([t]),quotes(l),dividends(l,t.account_id));
 l.edit('investment_trade',t.id,{payload:JSON.stringify(t)});
}
export function removeTrade(l:Ledger,id:string):void {const t=trades(l).find((t:Trade)=>t.id===id);if(!t)return;positions(trades(l,t.account_id).filter((t:Trade)=>t.id!==id),[],dividends(l,t.account_id));l.edit('investment_trade',id,{},true);}
export function validSymbol(s:string):boolean {return /^(FUND|SH|SZ):\d{6}$/.test(s);}
export function validQuote(q:Quote,now:number=Date.now()):boolean {if(!q||!validSymbol(q.symbol)||!q.price||!q.date||!/^\d{4}-\d{2}-\d{2}$/.test(q.date)||!Number.isSafeInteger(q.fetched_at)||q.fetched_at<0)return false;try{if(units(q.price)==='0')return false;}catch{return false;}const d=new Date(q.date+'T00:00:00+08:00');return Number.isFinite(d.getTime())&&d.getTime()<=now&&new Date(d.getTime()+8*3600000).toISOString().slice(0,10)===q.date;}
export function retainQuote(old:Quote|undefined,q:Quote,now:number=Date.now()):Quote {
 if(old&&old.symbol!==q.symbol)throw new Error('行情代码不匹配');
 const prior=old&&validQuote(old,now)?old:undefined;
 let error=q.error||'';
 if(!error&&!validQuote(q,now))error='更新失败，保留已有报价';
 if(!error&&prior&&(q.date!<prior.date!||q.date===prior.date&&q.fetched_at<prior.fetched_at))error='返回行情早于已有报价，已保留';
 if(!error)return q;
 return prior?{symbol:prior.symbol,price:prior.price,date:prior.date,source:prior.source,fetched_at:prior.fetched_at,error:error}
   :{symbol:q.symbol,source:q.source||'手机公开行情',fetched_at:0,error:error};
}
export function saveQuotes(l:Ledger,incoming:Quote[]):void {
 const prior=quotes(l),merged=new Map<string,Quote>(),now=Date.now();
 for(const q of incoming){
  if(!validSymbol(q.symbol))throw new Error('行情代码无效');
  const current=merged.get(q.symbol)||prior.find((p:Quote)=>p.symbol===q.symbol);
  merged.set(q.symbol,retainQuote(current,q,now));
 }
 // Manual and fetched prices are shared. Validate every affected account before the first write.
 const updates=Array.from(merged.values()),all=trades(l);
 const accounts=Array.from(new Set(all.filter(t=>merged.has(t.market+':'+t.instrument_code)).map(t=>t.account_id)));
 for(const id of accounts)positions(all.filter(t=>t.account_id===id),updates,dividends(l,id),now);
 updates.forEach((q:Quote)=>l.edit('investment_quote',q.symbol,{payload:JSON.stringify(q)}));
}
export function availableIn(a:LedgerRecord,ledgerID:string):boolean {const text=str(a,'ledger_scope_json');if(!text)return true;try{const scope=JSON.parse(text) as string[];return Array.isArray(scope)&&scope.every((s:string)=>typeof s==='string')&&(scope.length===0||scope.includes(ledgerID));}catch{return false;}}
export function includedAsset(a:LedgerRecord):boolean {return !a.deleted&&a.values['include_net_assets']!==false&&(!str(a,'currency')||str(a,'currency')==='CNY')&&str(a,'kind')!=='VIRTUAL';}
export function accountValue(l:Ledger,a:LedgerRecord):AccountValue {
 let cash:number|null=typeof a.values['balance_as_of']==='number'&&typeof a.values['balance_minor']==='number'?safe(num(a,'balance_minor')):null;const at=num(a,'balance_as_of');
 if(cash!==null)for(const t of l.transactions())if(num(t,'occurred_at')>=at){const n=safe(num(t,'amount_minor'));if(str(t,'account_id')===a.entity_id)cash=safe(cash+(str(t,'direction')==='INCOME'&&!str(t,'to_account_id')?n:-n));if(str(t,'to_account_id')===a.entity_id)cash=safe(cash+n);}
 let holdings=0,missing=0,receivable=0,unreconciled=0;
 if(str(a,'kind')==='INVESTMENT'){
  const ts=trades(l,a.entity_id);positions(ts,quotes(l),dividends(l,a.entity_id)).forEach((p:Position)=>{if(p.quantityText!=='0'){if(p.valueMinor===null||p.dividendQuotePending)missing++;else holdings=safe(holdings+p.valueMinor);}});
  const income=dividends(l,a.entity_id);income.forEach(d=>{receivable=safe(receivable+dividendPending(d,Date.now()));if(dividendPaid(d,Date.now())&&!d.legacy_trade_id&&(cash===null||d.received_at!>at))unreconciled=safe(unreconciled+d.actual_net_minor!);});
  if(cash!==null)for(const t of ts.filter((t:Trade)=>t.occurred_at>=at)){if(t.action==='BUY')cash=safe(cash-t.cash_minor-t.fee_minor);else if(['SELL','DIVIDEND'].includes(t.action))cash=safe(cash+t.cash_minor-t.fee_minor);}
 }
 return {cashMinor:cash,holdingsMinor:holdings,knownHoldingsMinor:holdings,missingQuotes:missing,totalMinor:cash===null||missing>0||unreconciled>0?null:safe(cash+holdings+receivable),receivableMinor:receivable,unreconciledDividendMinor:unreconciled};
}
export function transfer(l:Ledger,id:string,from:string,to:string,amount:string,at:number,ledger:string,note:string=''):void {const a=l.find('account',from),b=l.find('account',to),book=l.find('ledger',ledger);if(!a||!b||a.deleted||b.deleted||!book||book.deleted||!availableIn(a,ledger)||!availableIn(b,ledger)||from===to||str(a,'currency')!=='CNY'||str(b,'currency')!=='CNY'||at<=0||!Number.isSafeInteger(at)||note.length>2000)throw new Error('请核对转出、转入账户与时间');l.edit('txn',id,{ledger_id:ledger,account_id:from,to_account_id:to,direction:'EXPENSE',amount_minor:parseMoney(amount),occurred_at:at,merchant:'账户转账',note:note,category_id:null,refund_of_id:null,tags_json:'[]',source:'MANUAL',confidence:'1.0',shortcut_external_key:''});}
export interface Budget {id:string;ledgerId:string;month:string;categoryId:string|null;amountMinor:number;}
export function saveBudget(l:Ledger,b:Budget):void {const book=l.find('ledger',b.ledgerId),cat=b.categoryId?l.find('category',b.categoryId):undefined;if(!b.id||!/^20\d{2}-(0[1-9]|1[0-2])$/.test(b.month)||b.amountMinor<=0||!Number.isSafeInteger(b.amountMinor)||!book||book.deleted||(b.categoryId&&(!cat||cat.deleted||str(cat,'ledger_id')!==b.ledgerId||str(cat,'kind')!=='EXPENSE')))throw new Error('请核对预算月份、分类和金额');const prior=l.find('budget',b.id);if(prior){const old=JSON.parse(str(prior,'payload')) as Budget;if(old.ledgerId!==b.ledgerId)throw new Error('预算不能移到另一账本');}l.edit('budget',b.id,{payload:JSON.stringify(b)});}
export function budgets(l:Ledger,ledger:string,month:string):Budget[]{return l.active('budget').map((r:LedgerRecord)=>{const b=JSON.parse(str(r,'payload')) as Budget;if(b.id!==r.entity_id||!Number.isSafeInteger(b.amountMinor)||b.amountMinor<=0)throw new Error('预算数据无效');return b;}).filter((b:Budget)=>b.ledgerId===ledger&&b.month===month);}
// Group once for the entire budget page. Totals and every category keep the
// same ledger refund, transfer and excluded-entry rules as the home summary.
export interface BudgetUsage { total:number; categories:Map<string,number>; }
// A linked refund inherits the original purchase's exclusion as well as its own.
export function budgetEligible(l:Ledger,r:LedgerRecord):boolean {
 if(r.deleted||str(r,'to_account_id')||r.values['exclude_from_budget']===true)return false;
 if(!str(r,'refund_of_id')||!l.isRefund(r))return true;
 const original=l.find('txn',str(r,'refund_of_id'));
 return !!original&&str(original,'ledger_id')===str(r,'ledger_id')&&original.values['exclude_from_budget']!==true;
}
export function budgetUsage(l:Ledger,ledgerId:string,month:string):BudgetUsage {
 const all:LedgerRecord[]=[], groups=new Map<string,LedgerRecord[]>(), parents=new Map<string,string>();
 for(const cat of l.active('category')){
  if(str(cat,'ledger_id')===ledgerId&&str(cat,'parent_id'))parents.set(cat.entity_id,str(cat,'parent_id'));
 }
 for(const r of l.transactions()){
  if(str(r,'ledger_id')!==ledgerId||localMonth(num(r,'occurred_at'))!==month||!budgetEligible(l,r))continue;
  const original=str(r,'refund_of_id')&&l.isRefund(r)?l.find('txn',str(r,'refund_of_id')):undefined;
  all.push(r);
  const id=str(original||r,'category_id');
  if(!id)continue;
  if(!groups.has(id))groups.set(id,[]);
  groups.get(id)!.push(r);
  const top=parents.get(id);
  if(top&&top!==id){
   if(!groups.has(top))groups.set(top,[]);
   groups.get(top)!.push(r);
  }
 }
 const categories=new Map<string,number>();
 groups.forEach((rows:LedgerRecord[],id:string)=>categories.set(id,l.totals(rows).expense));
 return {total:l.totals(all).expense,categories:categories};
}
export function budgetSpent(l:Ledger,b:Budget):number {
 const usage=budgetUsage(l,b.ledgerId,b.month);
 return b.categoryId?usage.categories.get(b.categoryId)||0:usage.total;
}
export function localMonth(at:number):string {const d=new Date(at);return d.getFullYear()+'-'+String(d.getMonth()+1).padStart(2,'0');}

// Price per share (yuan) to eight decimals, rounded once, using the exact share count.
export function averageHoldingCost(costMinor:number,quantity:string):string {
 const shares=units(quantity);
 if(shares==='0'||costMinor<0||!Number.isSafeInteger(costMinor))return '';
 return unitsText(divideRounded(String(costMinor)+'00000000000000',shares));
}
export function saveManualQuote(l:Ledger,account:string,symbol:string,price:string,date:string):void {
 const q:Quote={symbol:symbol,price:decimalText(price.trim()),date:date.trim(),source:'手动报价',fetched_at:Date.now()};
 if(!account||!validQuote(q))throw new Error('请核对价格和日期，不能使用零价或将来的日期');
 const current=quotes(l);
 const found=positions(trades(l,account),current,dividends(l,account)).find((p:Position)=>p.symbol===symbol);
 if(!found||found.quantityText==='0')throw new Error('未找到对应持仓，请重新选择');
 if(found.quote?.date&&found.quote.date>q.date!)throw new Error('已有更新日期的报价，未覆盖');
 if(found.quote&&found.quote.date===q.date&&found.quote.price&&decimalText(found.quote.price)===q.price&&!found.quote.error)return;
 saveQuotes(l,[q]);
}

export interface InvestmentSummary {count:number;cost:number;value:number|null;totalReturn:number|null;missing:number;pending:number;}
export function summarizePositions(rows:Position[]):InvestmentSummary {
 const result:InvestmentSummary={count:0,cost:0,value:0,totalReturn:0,missing:0,pending:0};
 for(const p of rows){
  if(p.quantityText!=='0'){
   result.count++;
   if(p.valueMinor===null){result.missing++;result.value=null;}
   else if(result.value!==null)result.value=safe(result.value+p.valueMinor);
   if(p.dividendQuotePending)result.pending++;
  }
  result.cost=safe(result.cost+p.costMinor);
  if(p.totalReturnMinor===null)result.totalReturn=null;
  else if(result.totalReturn!==null)result.totalReturn=safe(result.totalReturn+p.totalReturnMinor);
 }
 return result;
}

// A screenshot has no reliable calendar date. Store only after an explicit date
// confirmation and never change an existing quote, including another account's.
export function useOpeningPrice(l:Ledger,account:string,symbol:string,price:string,date:string):boolean {
 const current=quotes(l);
 if(current.some(q=>q.symbol===symbol&&validQuote(q)))return false;
 const q:Quote={symbol:symbol,price:decimalText(price),date:date,source:'截图参考价（已核对）',fetched_at:Date.now()};
 if(!validQuote(q))throw new Error('请确认截图日期与现价，不能使用未来日期');
 const all=trades(l).filter(t=>t.market+':'+t.instrument_code===symbol);
 if(!account||all.length!==1||all[0].account_id!==account||all[0].action!=='OPENING')return false;
 saveQuotes(l,[q]);return true;
}
