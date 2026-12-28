/** Only task metadata is persisted. No screenshot or financial fields. */
export type CapturePhase='waiting'|'recognizing'|'ready'|'reviewed'|'cancelled'|'interrupted'|'failed';
export interface CaptureSession {
  schema:number;id:string;phase:CapturePhase;startedAt:number;dueAt:number;expiresAt:number;reason:string;
}
const PHASES:CapturePhase[]=['waiting','recognizing','ready','reviewed','cancelled','interrupted','failed'];
export function readCaptureSession(text:string):CaptureSession|undefined {
  if(!text)return undefined;
  const s=JSON.parse(text) as CaptureSession;
  if(!s||s.schema!==1||!PHASES.includes(s.phase)||!/^[-a-zA-Z0-9]{1,80}$/.test(s.id)||
    ![s.startedAt,s.dueAt,s.expiresAt].every((n:number)=>Number.isSafeInteger(n)&&n>0)||
    s.dueAt<=s.startedAt||s.expiresAt<=s.dueAt||s.expiresAt-s.startedAt>180000||
    !['','foreground','late','expired','interrupted','cancelled','failed'].includes(s.reason))throw new Error('截屏任务状态无效，请重新发起');
  return {schema:1,id:s.id,phase:s.phase,startedAt:s.startedAt,dueAt:s.dueAt,expiresAt:s.expiresAt,reason:s.reason};
}
export function newCaptureSession(id:string,now:number,seconds:number,grantedMs:number):CaptureSession {
  if(![5,10,20,60].includes(seconds)||!Number.isFinite(grantedMs)||grantedMs<seconds*1000+30000)throw new Error('系统本次允许的后台时间不足，请缩短倒计时后重试');
  const s:CaptureSession={schema:1,id:id,phase:'waiting',startedAt:now,dueAt:now+seconds*1000,expiresAt:now+Math.min(grantedMs-7000,seconds*1000+60000),reason:''};
  return readCaptureSession(JSON.stringify(s))!;
}
export function captureStartIssue(s:CaptureSession,now:number,foreground:boolean):string {
  if(s.phase!=='waiting')return 'cancelled';
  if(!Number.isSafeInteger(now)||now<s.dueAt||now>s.dueAt+5000)return 'late';
  if(now>=s.expiresAt)return 'expired';
  if(foreground)return 'foreground';
  return '';
}
export function recoveredCaptureSession(s:CaptureSession):CaptureSession {
  if(s.phase==='waiting'||s.phase==='recognizing')return {...s,phase:'interrupted',reason:'interrupted'};
  return s;
}
export function captureSessionText(s:CaptureSession):string {
  if(s.phase==='waiting')return '已开始倒计时，请切到目标账单；只截取一次';
  if(s.phase==='recognizing')return '正在本机识别本次截图';
  if(s.phase==='reviewed')return '本次截图的待核对已处理';
  if(s.phase==='ready')return '待核对已保存在本机，返回归账后核对；尚未入账';
  if(s.reason==='foreground')return '仍停留在归账，本次未截屏；请重新开始并切到目标账单';
  if(s.reason==='late')return '本次倒计时已过期，没有补截当前页面；请重新发起';
  if(s.reason==='expired')return '系统允许的任务时间已结束，没有入账；可从相册选择，识别仍占用时请重启后再试';
  if(s.phase==='interrupted')return '上次截屏被中断，未自动重试；已保存的待核对仍保留';
  if(s.phase==='cancelled')return '本次截屏已取消，不会继续读取画面';
  return '本次截屏未完成，没有入账；可重新截屏或从相册选择';
}
