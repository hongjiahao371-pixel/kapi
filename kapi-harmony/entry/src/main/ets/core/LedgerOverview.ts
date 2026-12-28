import { Ledger, LedgerRecord, Totals, num, moneyText } from './Ledger';
import { movePeriod } from './PeriodStatistics';

export interface DailyRows { key:string; date:string; week:string; summary:string; rows:LedgerRecord[]; }
export interface BookOverview { totals:Totals; days:DailyRows[]; count:number; }

export function shiftOverviewMonth(month:string,period:string,offset:number):string {
  if(!/^\d{4}-(0[1-9]|1[0-2])$/.test(month))throw new Error('年月无效');
  const next=movePeriod(month+'-01','月',period==='年'?12*offset:offset);
  if(next<'1901-01-01'||next>'2099-12-31')throw new Error('已到可查看的日期范围');
  return next.slice(0,7);
}

// Follow the ledger's local calendar, including at midnight. A partially displayed
// day still reports the whole day. Refund links may refer to another period.
function localKey(day:Date):string{
  return day.getFullYear()+'-'+String(day.getMonth()+1).padStart(2,'0')+'-'+String(day.getDate()).padStart(2,'0');
}
function dailySummary(t:Totals):string{
  const pieces:string[]=[];
  if(t.expense!==0)pieces.push('净支出 ¥ '+moneyText(t.expense));
  if(t.income!==0)pieces.push('收入 ¥ '+moneyText(t.income));
  return pieces.join('  ·  ')||(t.count?'收支相抵':'');
}
export function bookOverview(ledger:Ledger,filtered:LedgerRecord[],limit:number,now:number):BookOverview{
  const days:DailyRows[]=[];
  const today=localKey(new Date(now));
  const previous=new Date(now);
  previous.setDate(previous.getDate()-1);
  const yesterday=localKey(previous);
  const rows=filtered.filter((r:LedgerRecord)=>!r.deleted);
  let i=0;
  while(i<rows.length&&i<limit){
    const start=i;
    const date=new Date(num(rows[start],'occurred_at'));
    const key=localKey(date);
    do{i++;}while(i<rows.length&&localKey(new Date(num(rows[i],'occurred_at')))===key);
    const label=key===today?'今天':key===yesterday?'昨天':(date.getMonth()+1)+'月'+date.getDate()+'日';
    days.push({key:key,date:label,week:'周'+'日一二三四五六'.charAt(date.getDay()),
      summary:dailySummary(ledger.totals(rows.slice(start,i))),rows:rows.slice(start,Math.min(i,limit))});
  }
  return {totals:ledger.totals(rows),days:days,count:rows.length};
}
