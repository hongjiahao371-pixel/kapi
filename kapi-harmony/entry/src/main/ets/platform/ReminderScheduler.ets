import { reminderAgentManager } from '@kit.BackgroundTasksKit';
import { notificationManager } from '@kit.NotificationKit';
import { common } from '@kit.AbilityKit';
import { Recurring } from '../core/Operations';
import { reminderPlan } from '../core/ReminderPlan';

const PREFIX='guizhang://scheduled-reminder/';
interface ReminderFailure {code?:number;}
function reminderFailure(e:Error):Error {
  const code=(e as ReminderFailure).code;
  if(code===1700002)return new Error('系统拒绝安排提醒（1700002），可能未获代理提醒准入或可用额度不足。本次未开启新提醒，应用内到期提示仍可使用。');
  if(code===201)return new Error('未取得系统代理提醒权限，本次没有安排提醒');
  return e;
}

// Notification IDs are app-wide. A replacement must not overwrite the old request before commit.
function reserveId(uri:string,used:Set<number>):number{
  let hash=0;
  for(let i=0;i<uri.length;i++)hash=(hash*31+uri.charCodeAt(i))%1000000000;
  let id=hash+1;
  while(used.has(id))id++;
  used.add(id);
  return id;
}

function calendarRequest(context:common.UIAbilityContext,uri:string,id:number,at:number,probe:boolean):reminderAgentManager.ReminderRequestCalendar{
  const d=new Date(at);
  return {reminderType:reminderAgentManager.ReminderType.REMINDER_TYPE_CALENDAR,notificationId:id,
    dateTime:{year:d.getFullYear(),month:d.getMonth()+1,day:d.getDate(),hour:d.getHours(),minute:d.getMinutes(),second:d.getSeconds()},
    title:probe?'归账日历提醒测试':'归账提醒',content:probe?'系统日历提醒已送达。此测试不会新增账单。':'有一项账单事项待处理，打开归账查看。',ringDuration:0,
    wantAgent:{pkgName:context.applicationInfo.name,abilityName:'EntryAbility',uri:uri}};
}

async function cancelIds(ids:number[]):Promise<number>{
  let failed=0;
  for(const id of ids){
    try{await reminderAgentManager.cancelReminder(id);}catch{failed++;}
  }
  return failed;
}

export class ReminderScheduler {
  private static locked:boolean=false;

  async authorize(context:common.UIAbilityContext):Promise<void>{
    if(!await notificationManager.isNotificationEnabled())await notificationManager.requestEnableNotification(context);
    if(!await notificationManager.isNotificationEnabled())throw new Error('系统通知未获允许，账单仍已保存在本机');
  }

  async reconcile(context:common.UIAbilityContext,scope:string,rows:Recurring[],enabled:boolean):Promise<number>{
    if(!scope)throw new Error('提醒空间无效');
    if(ReminderScheduler.locked)throw new Error('提醒正在更新，请稍后重试');
    ReminderScheduler.locked=true;
    try{
      const desired=enabled?reminderPlan(scope,rows):[];
      if(desired.length&&!await notificationManager.isNotificationEnabled())throw new Error('系统通知已关闭，请在设置中重新允许');
      const prefix=PREFIX+encodeURIComponent(scope)+'/';
      const current=await reminderAgentManager.getAllValidReminders();
      const used=new Set<number>(current.map((r)=>r.reminderReq.notificationId||0));
      const matching=current.filter((r)=>{
        const uri=r.reminderReq.wantAgent?.uri||'';
        return uri.startsWith(prefix)&&!uri.startsWith(prefix+'probe/');
      });
      const keep=new Set<number>();
      const added:number[]=[];
      try{
        for(const event of desired){
          const uri=prefix+encodeURIComponent(JSON.stringify([event.key,event.signature]));
          const old=matching.find((r)=>r.reminderReq.wantAgent?.uri===uri&&(r.reminderReq.notificationId||0)>0);
          if(old){keep.add(old.reminderId);continue;}
          const request=calendarRequest(context,uri,reserveId(uri,used),event.at,false);
          added.push(await reminderAgentManager.publishReminder(request));
        }
      }catch(e){
        const failure=reminderFailure(e as Error);
        const failed=await cancelIds(added);
        if(failed)throw new Error(failure.message+' 有 '+failed+' 项新预约未能撤回，请重试更新。');
        throw failure;
      }
      const stale=matching.filter((r)=>!keep.has(r.reminderId)).map((r)=>r.reminderId);
      const failed=await cancelIds(stale);
      if(failed)throw new Error('有 '+failed+' 项旧提醒未能取消，请重试更新');
      return desired.length;
    }finally{ReminderScheduler.locked=false;}
  }

  async probe(context:common.UIAbilityContext,scope:string=''):Promise<number>{
    return this.publishProbe(context,scope,false);
  }

  async probeCalendar(context:common.UIAbilityContext,scope:string):Promise<number>{
    if(!context.applicationInfo.debug||!/^test-[^|]+\|offline$/.test(scope))throw new Error('日历测试仅可用于离线调试账本');
    return this.publishProbe(context,scope,true);
  }

  private async publishProbe(context:common.UIAbilityContext,scope:string,calendar:boolean):Promise<number>{
    if(ReminderScheduler.locked)throw new Error('提醒正在更新，请稍后重试');
    ReminderScheduler.locked=true;
    try{
      await this.authorize(context);
      const uri=scope?PREFIX+encodeURIComponent(scope)+'/probe/'+(calendar?'calendar':'timer'):'guizhang://reminder-probe';
      const current=await reminderAgentManager.getAllValidReminders();
      if(current.some((r)=>r.reminderReq.wantAgent?.uri===uri))throw new Error('已有同类测试提醒等待送达，请稍后再试');
      const id=reserveId(uri,new Set<number>(current.map((r)=>r.reminderReq.notificationId||0)));
      if(calendar)return await reminderAgentManager.publishReminder(calendarRequest(context,uri,id,Date.now()+30000,true));
      const timer:reminderAgentManager.ReminderRequestTimer={reminderType:reminderAgentManager.ReminderType.REMINDER_TYPE_TIMER,
        triggerTimeInSeconds:15,notificationId:id,title:'归账提醒测试',content:'系统提醒已送达。此测试不会新增账单。',ringDuration:0,
        wantAgent:{pkgName:context.applicationInfo.name,abilityName:'EntryAbility',uri:uri}};
      return await reminderAgentManager.publishReminder(timer);
    }catch(e){throw reminderFailure(e as Error);}
    finally{ReminderScheduler.locked=false;}
  }
}
