import { Ledger, LedgerRecord, Totals, num, str } from './Ledger';
import { budgetEligible, safe } from './Finance';
import { localDate, Recurring } from './Operations';

export interface PlannerDay {
  date:string;
  day:number;
  rows:LedgerRecord[];
  totals:Totals;
  budgetDelta:number;
  spent:number;
}
export interface PlannerMonth {
  days:PlannerDay[];
  firstColumn:number;
  peak:number;
}

// The ledger and budget use local calendar days. Build complete day buckets first.
// Clamping a negative refund before accumulating would overstate later spend.
export function plannerMonth(l:Ledger,book:string,month:string):PlannerMonth {
  if(!/^(19|20)\d{2}-(0[1-9]|1[0-2])$/.test(month))throw new Error('年月无效');
  const first=new Date(month+'-01T12:00:00');
  const count=new Date(first.getFullYear(),first.getMonth()+1,0).getDate();
  const buckets:LedgerRecord[][]=Array.from({length:count},():LedgerRecord[]=>[]);
  for(const r of l.transactions()){
    if(str(r,'ledger_id')!==book)continue;
    const d=new Date(num(r,'occurred_at'));
    if(d.getFullYear()===first.getFullYear()&&d.getMonth()===first.getMonth())buckets[d.getDate()-1].push(r);
  }
  const days:PlannerDay[]=[];
  let net=0,peak=0;
  buckets.forEach((rows:LedgerRecord[],i:number)=>{
    const amount=l.totals(rows.filter((r:LedgerRecord)=>budgetEligible(l,r))).expense;
    net=safe(net+amount);
    peak=Math.max(peak,net);
    days.push({date:month+'-'+String(i+1).padStart(2,'0'),day:i+1,rows:rows,
      totals:l.totals(rows),budgetDelta:amount,spent:Math.max(0,net)});
  });
  return {days:days,firstColumn:(first.getDay()+6)%7,peak:peak};
}

export function defaultPlannerDay(month:PlannerMonth,today:string):number {
  const active=month.days.find((v:PlannerDay)=>v.date===today);
  if(active)return active.day;
  const last=month.days.filter((v:PlannerDay)=>v.rows.length>0);
  return last.length?last[last.length-1].day:1;
}

// The same month-end clamping as advanceRecurring. The first displayed due date
// is never silently advanced, even when overdue.
export function dueDates(first:string,frequency:string,anchor:number,count:number):string[] {
  const d=new Date(first+'T12:00:00');
  if(!/^20\d{2}-\d{2}-\d{2}$/.test(first)||!Number.isFinite(d.getTime())||localDate(d.getTime()).slice(0,10)!==first||
      !['ONCE','MONTHLY','YEARLY'].includes(frequency)||!Number.isInteger(count)||count<1||count>120)
    throw new Error('请核对日期、周期和期数');
  const day=anchor||d.getDate();
  if(!Number.isInteger(day)||day<1||day>31)throw new Error('日期无效');
  const dates:string[]=[first];
  if(frequency==='ONCE')return dates;
  while(dates.length<count){
    d.setDate(1);
    d.setMonth(d.getMonth()+(frequency==='MONTHLY'?1:12));
    if(d.getFullYear()>2099)break;
    d.setDate(Math.min(day,new Date(d.getFullYear(),d.getMonth()+1,0).getDate()));
    dates.push(localDate(d.getTime()).slice(0,10));
  }
  return dates;
}

export function previewReminder(r:Recurring):string {
  if(!r.enabled||r.frequency==='ONCE')return '';
  try{
    const dates=dueDates(r.nextDate,r.frequency,r.anchorDay,4).slice(1);
    return dates.length?'后续到期日  '+dates.join('  ·  '):'已到支持的最后一期';
  }catch{return '请核对计划日期';}
}
