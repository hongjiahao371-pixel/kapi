import { Ledger, str } from './Ledger';
import { Trade, trades, positions, safe, decimal, validSymbol } from './Finance';
import { chinaDay, dayTime, plusDays } from './InvestmentDates';
import { importHash } from './ImportHash';
export interface InvestmentDividend {
 id:string;account_id:string;instrument_code:string;name:string;market:string;record_date:string;ex_date:string;payment_date?:string|null;entitled_quantity:string;expected_net_minor:number;actual_net_minor?:number|null;received_at?:number|null;legacy_trade_id?:string|null;included_in_opening?:boolean;entitlement_confirmed?:boolean;announcement_source?:string|null;announcement_url?:string|null;announcement_per_unit?:string|null;
}
export function dividendSymbol(d:InvestmentDividend):string{return d.market+':'+d.instrument_code;}
export function dividendKey(d:InvestmentDividend):string{return [d.account_id,d.market,d.instrument_code,d.ex_date].join('|');}
export function dividendID(d:InvestmentDividend):string{return 'div:'+importHash(dividendKey(d));}
export function validateDividend(d:InvestmentDividend):void{
 if(!d||['id','account_id','instrument_code','name','market','record_date','ex_date','entitled_quantity'].some(k=>typeof (d as unknown as Record<string,unknown>)[k]!=='string')||['included_in_opening','entitlement_confirmed'].some(k=>(d as unknown as Record<string,unknown>)[k]!==undefined&&typeof (d as unknown as Record<string,unknown>)[k]!=='boolean')||!d.id||!d.account_id||!d.name||d.name.length>120||!validSymbol(dividendSymbol(d))||decimal(d.entitled_quantity)<=0||!Number.isSafeInteger(d.expected_net_minor)||d.expected_net_minor<1||d.expected_net_minor>99999999999)throw new Error('请核对分红账户、证券、权益份额及预计净额');
 if([d.payment_date,d.legacy_trade_id,d.announcement_source,d.announcement_url,d.announcement_per_unit].some(v=>v!=null&&(typeof v!=='string'||v.length>2048)))throw new Error('分红来源或日期格式无效');
 if(dayTime(d.record_date)>dayTime(d.ex_date)||d.payment_date&&dayTime(d.payment_date)<dayTime(d.ex_date))throw new Error('请核对登记日、除息日和预计到账日');
 if((d.actual_net_minor==null)!==(d.received_at==null))throw new Error('实际净分红和到账时间需一起填写');
 if(d.received_at!=null&&(!d.entitlement_confirmed||!Number.isSafeInteger(d.received_at)||d.received_at<=0||chinaDay(d.received_at)<d.ex_date||!Number.isSafeInteger(d.actual_net_minor)||d.actual_net_minor!<0||d.actual_net_minor!>99999999999))throw new Error('分红到账时间或净额无效');
 if(d.legacy_trade_id&&(!d.received_at||d.included_in_opening))throw new Error('关联已有分红需核对到账信息，不能同时标记已包含期初');
}
export function validateDividends(rows:InvestmentDividend[],events:Trade[]):void{
 rows.forEach(validateDividend);if(new Set(rows.map(d=>d.id)).size!==rows.length||new Set(rows.map(dividendKey)).size!==rows.length)throw new Error('同一账户、证券、除息日存在重复分红');
 const linked=rows.map(d=>d.legacy_trade_id).filter((s):s is string=>!!s);if(new Set(linked).size!==linked.length)throw new Error('同一笔现金分红不能关联两次');
 rows.forEach(d=>{const history=events.filter(t=>t.account_id===d.account_id&&t.market+':'+t.instrument_code===dividendSymbol(d));if(!history.length)throw new Error(d.name+' 缺少投资记录，请先核对持仓');const opening=history.find(t=>t.action==='OPENING');if(opening&&d.ex_date<=chinaDay(opening.occurred_at)&&!d.included_in_opening&&!d.legacy_trade_id)throw new Error('分红与期初快照重叠，请确认是否已包含在期初成本中');
 if(d.legacy_trade_id){const old=history.find(t=>t.id===d.legacy_trade_id&&t.action==='DIVIDEND');if(!old||old.cash_minor-old.fee_minor!==d.actual_net_minor||old.occurred_at!==d.received_at)throw new Error('关联的现金分红净额或到账时间不一致');}
 const through=d.announcement_source?[d.received_at?chinaDay(d.received_at):'',d.payment_date?plusDays(d.payment_date,14):plusDays(d.ex_date,45)].sort().pop()!:d.received_at?chinaDay(d.received_at):d.payment_date||plusDays(d.ex_date,45);
 if(history.some(t=>t.action==='DIVIDEND'&&!linked.includes(t.id)&&chinaDay(t.occurred_at)>=d.ex_date&&chinaDay(t.occurred_at)<=through&&(!!d.announcement_source||t.cash_minor-t.fee_minor===(d.actual_net_minor??d.expected_net_minor))))throw new Error('已有相关现金分红，请关联原记录并核对净额，不要重复登记');});
}
export function dividends(l:Ledger,account:string='',includeDeleted:boolean=false):InvestmentDividend[]{return l.state.rows.filter(r=>r.entity==='investment_dividend'&&(includeDeleted||!r.deleted)).map(r=>{const d=JSON.parse(str(r,'payload')) as InvestmentDividend;if(d.id!==r.entity_id)throw new Error('分红身份无效');validateDividend(d);return d;}).filter(d=>!account||d.account_id===account);}
export function dividendStatus(d:InvestmentDividend,now:number=Date.now()):string{return !d.entitlement_confirmed?'待登记确认':chinaDay(now)<d.ex_date?'待除息':d.received_at!=null&&d.received_at<=now?'已到账':'应收待到账';}
export function dividendEarned(d:InvestmentDividend,now:number):boolean{return !!d.entitlement_confirmed&&d.ex_date<=chinaDay(now);}
export function dividendPaid(d:InvestmentDividend,now:number):boolean{return d.received_at!=null&&d.received_at<=now;}
export function dividendPending(d:InvestmentDividend,now:number):number{return dividendEarned(d,now)&&!dividendPaid(d,now)?d.expected_net_minor:0;}
export function dividendCash(d:InvestmentDividend,now:number):number{return dividendPaid(d,now)&&!d.legacy_trade_id?d.actual_net_minor!:0;}
export function estimateDividendQuantity(events:Trade[],date:string):string{return positions(events.filter(t=>t.occurred_at<dayTime(plusDays(date,1))))[0]?.quantityText||'0';}
export function saveDividend(l:Ledger,d:InvestmentDividend,creating:boolean=false,now:number=Date.now()):void{
 validateDividend(d);if(d.entitlement_confirmed&&d.record_date>chinaDay(now)||d.received_at!=null&&d.received_at>now)throw new Error('权益登记日或实际到账时间不能在未来');
 const account=l.find('account',d.account_id);if(!account||account.deleted||str(account,'kind')!=='INVESTMENT'||str(account,'currency')!=='CNY')throw new Error('请选择有效人民币投资账户');
 const old=dividends(l);if(old.some(v=>(creating||v.id!==d.id)&&(v.id===d.id||dividendKey(v)===dividendKey(d))))throw new Error('已有该账户、证券和除息日的分红，请修改原记录');const prior=old.find(v=>v.id===d.id);if(prior&&(prior.account_id!==d.account_id||dividendSymbol(prior)!==dividendSymbol(d)))throw new Error('已有分红不能更换账户或证券');
 validateDividends(old.filter(v=>v.account_id===d.account_id&&v.id!==d.id).concat([d]),trades(l,d.account_id));l.edit('investment_dividend',d.id,{payload:JSON.stringify(d)});
}
export function receiveDividend(l:Ledger,id:string,net:number,at:number,now:number=Date.now()):void{const d=dividends(l).find(v=>v.id===id);if(!d)throw new Error('分红记录不存在');if(d.received_at!=null){if(d.actual_net_minor!==net||d.received_at!==at)throw new Error('已确认到账，修正请进入编辑');return;}saveDividend(l,{...d,actual_net_minor:net,received_at:at},false,now);}
export function removeDividend(l:Ledger,id:string):void {if(!dividends(l).some(d=>d.id===id))throw new Error('分红记录不存在');l.edit('investment_dividend',id,{},true);}
