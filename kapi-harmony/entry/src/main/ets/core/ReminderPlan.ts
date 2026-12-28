import { Recurring } from './Operations';
export interface ReminderEvent { key:string; at:number; signature:string; }
// The OS schedules a notification, never a financial transaction. No title or amount is exposed on the lock screen.
export function reminderPlan(scope:string,rows:Recurring[],now:number=Date.now()):ReminderEvent[]{
  if(!scope)throw new Error('提醒空间无效');
  const out:ReminderEvent[]=[];
  rows.filter((r:Recurring)=>r.enabled).forEach((r:Recurring)=>{
    if(!/^20\d\d-\d\d-\d\d$/.test(r.nextDate))throw new Error('提醒日期无效');
    const date=new Date(r.nextDate+'T09:00:00');
    const rendered=date.getFullYear()+'-'+String(date.getMonth()+1).padStart(2,'0')+'-'+String(date.getDate()).padStart(2,'0');
    if(!Number.isFinite(date.getTime())||rendered!==r.nextDate)throw new Error('提醒日期无效');
    // Past dates remain visible in the app; never create a storm of immediate notifications.
    if(date.getTime()<=now)return;
    const key=JSON.stringify([scope,r.id]);if(out.some((e:ReminderEvent)=>e.key===key))throw new Error('提醒身份重复');
    out.push({key:key,at:date.getTime(),signature:JSON.stringify([date.getTime(),r.frequency])});
  });
  if(out.length>64)throw new Error('一次最多安排 64 项提醒，请减少启用的提醒数量');
  return out.sort((a:ReminderEvent,b:ReminderEvent)=>a.at-b.at);
}
