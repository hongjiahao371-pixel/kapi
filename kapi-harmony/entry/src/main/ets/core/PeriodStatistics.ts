import { Ledger, LedgerRecord, Totals, num, str } from './Ledger';
import { safe } from './Finance';
import { chinaDay, dayTime, plusDays } from './InvestmentDates';

export interface StatisticsRange {from:string;until:string;label:string;}
export interface CategoryAmount {id:string;name:string;minor:number;rows:LedgerRecord[];share:number;}
export interface PeriodStatistics {
  range:StatisticsRange; totals:Totals; categories:CategoryAmount[]; trend:number[]; maximum:number;
}

export function movePeriod(day:string,period:string,offset:number):string {
  if(!Number.isInteger(offset))throw new Error('日期偏移无效');
  const d=new Date(dayTime(day)+8*3600000);
  if(period==='周')return plusDays(day,offset*7);
  if(period==='月')d.setUTCMonth(d.getUTCMonth()+offset,1);
  else if(period==='年')d.setUTCFullYear(d.getUTCFullYear()+offset,0,1);
  else throw new Error('统计周期无效');
  return d.toISOString().slice(0,10);
}

export function statisticsRange(day:string,period:string):StatisticsRange {
  const weekday=new Date(dayTime(day)+8*3600000).getUTCDay();
  const from=period==='周'?plusDays(day,-((weekday+6)%7)):movePeriod(day,period,0);
  const until=movePeriod(from,period,1);
  const label=period==='周'?from+' 至 '+plusDays(until,-1):period==='月'?from.slice(0,7):from.slice(0,4)+' 年';
  return {from:from,until:until,label:label};
}

// Use a single index of live transactions in the selected book. A previous-period sale
// can be the original of this period's refund, but a different book can never supply it.
export function periodStatistics(l:Ledger,book:string,day:string,period:string,direction:string):PeriodStatistics {
  const range=statisticsRange(day,period),a=dayTime(range.from),b=dayTime(range.until);
  const totals:Totals={income:0,expense:0,balance:0,count:0};
  const groups=new Map<string,CategoryAmount>();
  const entries=l.transactions().filter((r:LedgerRecord)=>str(r,'ledger_id')===book&&!str(r,'to_account_id'));
  const originals=new Map<string,LedgerRecord>();
  const labels=new Map<string,LedgerRecord>();
  l.active('category').forEach((r:LedgerRecord)=>{if(str(r,'ledger_id')===book)labels.set(r.entity_id,r);});
  entries.forEach((r:LedgerRecord)=>{if(str(r,'direction')==='EXPENSE')originals.set(r.entity_id,r);});
  const trend:number[]=Array.from({length:12},()=>0);
  for(const r of entries){
    const time=num(r,'occurred_at'),kind=str(r,'direction');
    if(time<a||time>=b||!['EXPENSE','INCOME'].includes(kind))continue;
    const original=kind==='INCOME'?originals.get(str(r,'refund_of_id')):undefined;
    const amount=safe(num(r,'amount_minor'));
    if(amount<0)throw new Error('统计金额无效');
    const delta=original?-amount:amount;
    const target=original?'EXPENSE':kind;
    if(target==='EXPENSE')totals.expense=safe(totals.expense+delta);
    else totals.income=safe(totals.income+delta);
    totals.count++;
    if(target!==direction)continue;
    if(period==='年'){
      const m=Number(chinaDay(time).slice(5,7))-1;
      trend[m]=safe(trend[m]+delta);
    }
    const category=labels.get(str(original||r,'category_id'));
    const id=category&&str(category,'kind')===target?category.entity_id:'';
    let group=groups.get(id);
    if(!group){
      group={id:id,name:category&&id?l.categoryPath(category):'未分类',minor:0,rows:[],share:0};
      groups.set(id,group);
    }
    group.minor=safe(group.minor+delta);
    group.rows.push(r);
  }
  totals.balance=safe(totals.income-totals.expense);
  const categories=Array.from(groups.values()).sort((x:CategoryAmount,y:CategoryAmount)=>y.minor-x.minor||x.name.localeCompare(y.name));
  const positive=categories.reduce((n:number,c:CategoryAmount)=>safe(n+Math.max(0,c.minor)),0);
  categories.forEach((c:CategoryAmount)=>{c.share=positive>0&&c.minor>0?100*(c.minor/positive):0;});
  const maximum=trend.reduce((n:number,v:number)=>Math.max(n,Math.abs(v)),1);
  return {range:range,totals:totals,categories:categories,trend:trend,maximum:maximum};
}
