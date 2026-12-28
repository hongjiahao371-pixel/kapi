export interface CaptureTapContext {foreground:boolean;pending:number;}
export interface CaptureTapResult {kind:string;token:number;message:string;}
export interface BallOptions {minutes:number;single:boolean;}
// Only device trials may opt in until the ACL change is clarified. Never persist a running session.
export function ballOptions(trial:boolean,minutes:number,single:boolean):BallOptions {
  if(!trial||![10,30,60,0].includes(minutes)||typeof single!=='boolean')return {minutes:10,single:false};
  return {minutes:minutes,single:single};
}
export function ballDurationText(minutes:number):string {
  if(minutes===0)return '手动关闭';
  return minutes===60?'1 小时':String(minutes)+' 分钟';
}
// STARTUP is monotonic and includes deep sleep. Re-check it on every click, even if a timer was suspended.
export function ballExpired(start:number,now:number,minutes:number):boolean {
  if(!Number.isSafeInteger(start)||!Number.isSafeInteger(now)||start<0||now<start)return true;
  return minutes!==0&&(![10,30,60].includes(minutes)||now-start>=minutes*60000);
}
/** Reserve one task synchronously before any asynchronous window/OCR work. */
export class CaptureTapGuard {
  private first:number=-1;
  private sequence:number=0;
  private running:number=0;
  private lastSingle:number=-1;
  tap(now:number,context:CaptureTapContext,single:boolean=false):CaptureTapResult {
    const result:CaptureTapResult={kind:'ignored',token:0,message:''};
    if(this.running)return result;
    if(!Number.isSafeInteger(now)||now<0){this.first=-1;return result;}
    if(context.foreground||context.pending>=5){
      this.first=-1;return {kind:'blocked',token:0,message:context.foreground?'请先切到支付账单详情':'已有 5 笔待核对，请先处理'};
    }
    if(single){
      this.first=-1;
      // One physical double click in single mode must not capture a second frame, even after a fast failure.
      if(this.lastSingle>=0&&now-this.lastSingle<=650)return result;
      this.lastSingle=now;this.running=++this.sequence;
      return {kind:'capture',token:this.running,message:'正在本机识别'};
    }
    const elapsed=this.first<0?-1:now-this.first;
    // Duplicated callbacks within 80 ms do not count as a second human gesture.
    if(elapsed>=0&&elapsed<80)return result;
    if(elapsed>=80&&elapsed<=650){
      this.first=-1;this.running=++this.sequence;
      return {kind:'capture',token:this.running,message:'正在本机识别'};
    }
    this.first=now;return {kind:'hint',token:0,message:'双击识别账单'};
  }
  current(token:number):boolean{return token>0&&this.running===token;}
  finish(token:number):void{if(this.current(token))this.running=0;}
  reset():void{this.first=-1;this.lastSingle=-1;this.running=0;this.sequence++;}
}

export const BALL_IDLE_MS:number=5000;

/** Visual state only. This class has no ability to capture, restore a window or modify a ledger. */
export class BallCaption {
  private revision:number=0;
  private timer:number=-1;
  private closed:boolean=false;
  private visible:boolean=false;
  private compact:boolean=false;
  private busy:boolean=false;
  private pending:Promise<void>=Promise.resolve();
  private render:(message:string,title:string)=>Promise<void>;
  private deadline:number=-1;
  private now:()=>number;
  constructor(render:(message:string,title:string)=>Promise<void>,now:()=>number=()=>Date.now()){
    this.render=render;this.now=now;
  }
  private disarm():void{
    if(this.timer>=0){clearTimeout(this.timer);this.timer=-1;}
  }
  // Serialize writes to this controller only. An old idle callback must never erase new feedback.
  private write(message:string,title:string='归账'):Promise<void>{
    const revision=++this.revision;
    this.pending=this.pending.then(async()=>{
      if(this.closed||revision!==this.revision)return;
      await this.render(message,title);
    }).catch(()=>{});
    return this.pending;
  }
  private arm():void{
    if(this.closed||this.busy||!this.visible||this.timer>=0)return;
    if(this.deadline<0)this.deadline=this.now()+BALL_IDLE_MS;
    // On return SceneBoard first reattaches the system ball. Repaint only after it exists.
    const delay=this.compact?350:Math.max(350,this.deadline-this.now());
    const revision=this.revision;
    this.timer=setTimeout(()=>{
      if(this.closed||!this.visible||revision!==this.revision)return;
      this.timer=-1;
      this.compact=true;
      this.write('');
    },delay);
  }
  setVisible(visible:boolean):void{
    if(this.closed||this.visible===visible)return;
    this.visible=visible;
    if(visible)this.arm();
    else{
      // A hidden ball may accept updates but silently discard them. Retain the original deadline.
      this.disarm();this.revision++;
    }
  }
  async show(message:string,processing:boolean,title:string='归账'):Promise<void>{
    if(this.closed)return;
    this.disarm();this.busy=processing;this.compact=false;
    this.deadline=processing?-1:this.now()+BALL_IDLE_MS;
    const write=this.write(message,title);
    const revision=this.revision;
    await write;
    if(revision===this.revision&&!processing){this.deadline=this.now()+BALL_IDLE_MS;this.arm();}
  }
  close():void{this.closed=true;this.revision++;this.disarm();}
}

// A summary is actionable only while visible. A second tap never doubles as a
// new screen capture, including during the foreground transition.
export class BallReviewGuard {
  private id:string='';
  private shownAt:number=-1;
  private blockedUntil:number=-1;
  private requested:string='';
  private restoreUntil:number=-1;
  present(id:string,now:number):void{
    this.clear();
    if(!id||!Number.isSafeInteger(now)||now<0)return;
    this.id=id;this.shownAt=now;
  }
  tap(now:number):string{
    if(!Number.isSafeInteger(now)||now<0)return 'ignore';
    if(this.requested&&now<this.restoreUntil)return 'ignore';
    if(now<this.blockedUntil)return 'ignore';
    if(!this.id)return 'capture';
    const age=now-this.shownAt;
    if(age<0||age>=BALL_IDLE_MS){
      this.clear();return 'ignore';
    }
    if(age<350)return 'ignore';
    this.requested=this.id;this.id='';this.restoreUntil=now+5000;
    this.blockedUntil=now+650;
    return 'review';
  }
  dismiss():void{this.id='';this.shownAt=-1;}
  failed():void{this.requested='';this.restoreUntil=-1;}
  consume(now:number):string{
    const id=this.requested;
    const valid=now>=this.restoreUntil-5000&&now<this.restoreUntil;
    this.failed();
    return valid?id:'';
  }
  clear():void{this.dismiss();this.failed();this.blockedUntil=-1;}
}
