import { shortcutWindowReady } from '../core/ShortcutSession';
import { common, abilityAccessCtrl } from '@kit.AbilityKit';
import { screenshot } from '@kit.ArkUI';
import type floatingBall from '@ohos.window.floatingBall';
import { deviceInfo, systemDateTime, commonEventManager } from '@kit.BasicServicesKit';
import { image } from '@kit.ImageKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { util } from '@kit.ArkTS';
import { Receipt, CaptureIdentity } from '../core/Receipt';
import { CaptureAccess, captureReceiptIssue, captureHint, captureIdentityText } from '../core/QuickCapture';
import { recognizeScreenFrame, attachCaptureEvidence } from './ScreenshotOCR';
import { diagnostics } from './Diagnostics';
import { backgroundTaskManager } from '@kit.BackgroundTasksKit';
import { CaptureInboxStore } from './CaptureInboxStore';
import { ballStatusCaption, receiptBallSummary } from '../core/BallSummary';
import { CaptureItem, pendingMatch, captureIdentity } from '../core/CaptureInbox';
import { CaptureSession, CapturePhase, newCaptureSession, captureStartIssue, captureSessionText } from '../core/CaptureSession';
import { CaptureSessionStore } from './CaptureSessionStore';
import { BallReviewGuard, BallCaption, CaptureTapGuard, ballOptions, ballExpired, BallOptions } from '../core/CaptureTap';
import { hilog } from '@kit.PerformanceAnalysisKit';

interface CaptureError {code?:number;}
class CaptureAttemptError extends Error {
  code:number;
  constructor(stage:string,code:number,issue:string='') {
    const label=stage==='window'?'闪控球窗口':stage==='capture'?'系统截屏':stage==='encode'?'图片处理':stage==='recognize'?'文字识别':stage==='receipt'?'账单核对':'截屏授权';
    super(issue||(label+'未完成'+(code?'（'+code+'）':'')));
    this.code=code;
  }
}
/** System window boundary; native tests substitute this port, never grant restricted permissions. */
export interface BallReviewPolicy {
  ledgerID?:string;
  saved:(r:Receipt)=>boolean;
  similar?:(r:Receipt)=>boolean;
  category:(r:Receipt)=>string;
  details:boolean;
}
export interface BallSelection {id:string;posted?:CaptureIdentity;}
// ':' cannot be present in a durable pending ID.
const POSTED_SELECTION=':posted';
export interface CaptureBallPort {
  listen(tap:()=>void,stopped:()=>void):void;
  start(single:boolean):Promise<void>;
  update(message:string,title?:string):Promise<void>;
  windowID():Promise<number>;
  restore():Promise<void>;
  close():Promise<void>;
}
class SystemCaptureBall implements CaptureBallPort {
  private controller:floatingBall.FloatingBallController;
  constructor(controller:floatingBall.FloatingBallController){this.controller=controller;}
  listen(tap:()=>void,stopped:()=>void):void{
    this.controller.on('click',tap);
    if(deviceInfo.sdkApiVersion>=26)try{this.controller.onDestroy(()=>stopped());}catch{}
    this.controller.on('stateChange',(state:floatingBall.FloatingBallState)=>{if(state===2)stopped();});
  }
  async start(single:boolean):Promise<void>{
    await this.controller.startFloatingBall({template:2,title:'归账',content:single?'单击识别账单':'双击识别账单'});
    if(deviceInfo.sdkApiVersion>=24)try{await this.controller.setFloatingBallVisibilityInApp(false);}catch{}
  }
  async update(message:string,title:string='归账'):Promise<void>{
    // Keep NORMAL throughout. The system rejects template changes on an existing ball.
    const params:floatingBall.FloatingBallParams={template:2,title:title,content:message};
    if(title!=='归账'){params.backgroundColor='#173564';params.titleColor='#FFFFFF';params.contentColor='#E1EDFF';}
    if(message.length===0&&deviceInfo.sdkApiVersion>=26)params.textUpdateAnimationType=1;
    await this.controller.updateFloatingBall(params);
  }
  async windowID():Promise<number>{return (await this.controller.getFloatingBallWindowInfo()).windowId;}
  async restore():Promise<void>{await this.controller.restoreMainWindow({bundleName:'cn.guizhang.ledger',abilityName:'EntryAbility'});}
  async close():Promise<void>{if(deviceInfo.sdkApiVersion>=26)try{this.controller.offDestroy();}catch{}try{this.controller.off('click');}catch{}try{this.controller.off('stateChange');}catch{}await this.controller.stopFloatingBall();}
}
/** One deliberate gesture, one in-memory frame. No polling, recording, gallery writes or cloud upload. */
export class QuickCapture {
  // Called only by the in-app button. A scene, a shortcut or a window-state change
  // can expose the button, but none of those events is permission to take a frame.
  private oneShot:boolean=false;
  private lastBackground:number=-1;
  private lastShortcut:number=-10000;
  private shotExpiry:number=-1;
  private shotStart:number=-1;
  private previousMatch:CaptureIdentity|undefined;
  private matchBook:string='';
  private matchUntil:number=0;
  recentMatch(namespace:string,book:string):CaptureIdentity|undefined{
    return namespace===this.namespace&&!!book&&book===this.matchBook&&this.uptime()<this.matchUntil?this.previousMatch:undefined;
  }
  private rememberMatch(receipt:Receipt,book:string):void{
    this.previousMatch=captureIdentity(receipt);this.matchBook=book;this.matchUntil=this.uptime()+120000;
  }
  async capturePrevious(context:common.UIAbilityContext,policy:BallReviewPolicy,valid:()=>boolean):Promise<void>{
    const now=this.uptime();
    if(this.oneShot||this.busy||this.arming||now-this.lastShortcut<900||!valid()||
      this.scheduled>=0||this.session?.phase==='waiting'||this.session?.phase==='recognizing')throw new Error('已有识别任务，请稍后再试');
    if(this.pendingCount()>=5||!this.inbox)throw new Error('请先处理待核对账单');
    if(this.shotExpiry>=0)await this.stop();
    const active=this.active;
    this.previousMatch=undefined;this.reportShortcut('');
    this.oneShot=true;this.lastShortcut=now;
    let suspension=-1;
    let created=false;
    let generation=this.generation;
    try{
      const access=await this.access(context);
      if(access.api<21||!access.captureGranted||!valid()||generation!==this.generation)throw new Error('请先在快捷记账中授权截屏');
      if(!active&&access.ballGranted&&access.ballSupported){
        await this.start(context,10,false,policy);
        created=this.active;
        if(!created)throw new Error('本次识别已取消');
        generation=this.generation;
      }
      if(!valid()||AppStorage.get<boolean>('captureAppForeground')!==true)throw new Error('页面已切换，未截屏');
      if(!this.screenEvents)this.watchScreen(generation);
      if(!this.screenEvents)throw new Error('无法检测锁屏，已取消');
      if(!this.active){
        const hold=backgroundTaskManager.requestSuspendDelay('完成一次主动账单识别',()=>{if(generation===this.generation)this.foregroundEpoch++;});
        suspension=hold.requestId;
      }
      const epoch=this.foregroundEpoch;
      this.review.clear();this.posted=undefined;this.clearSummary();
      this.lastBackground=-1;this.shotStart=this.uptime();
      await context.moveAbilityToBackground();
      // Bounded animation wait only. No screen polling, no automatic retry.
      await new Promise<void>((resolve)=>{setTimeout(resolve,730);});
      if(generation!==this.generation||epoch!==this.foregroundEpoch||!valid()||!this.shortcutReady())throw new Error('窗口未收起或已切换，本次未截屏');
      const controller=this.ball;
      if(controller){
        await this.handleTap(context,controller,true);
      }else{
        const receipt=await this.capture(context);
        if(generation!==this.generation||epoch!==this.foregroundEpoch||!valid())return;
        if(policy.saved(receipt)){
          this.rememberMatch(receipt,policy.ledgerID||'');this.reportShortcut('这笔已记过，可查看原单');
        }else{
          const previous=pendingMatch(this.inbox?.snapshot()||[],receipt);
          if(previous&&(!previous.ledgerID||previous.ledgerID!==policy.ledgerID)){
            this.reportShortcut('已有待核对，请先核对所属账本');return;
          }
          if(!previous)await this.publish(receipt,generation,policy.ledgerID||'');
          if(generation!==this.generation||!valid())return;
          this.reportShortcut(policy.similar?.(receipt)?'疑似重复，请核对原单':previous?'已有待核对，未重复添加':'已识别，返回归账核对');
        }
      }
    }catch(e){
      if(generation===this.generation){
        const message=(e as Error).message||'识别中断，请重试';
        this.reportShortcut(message);
        if(created)await this.stop();
        throw new Error(message);
      }
    }finally{
      if(suspension>=0)try{backgroundTaskManager.cancelSuspendDelay(suspension);}catch{}
      this.oneShot=false;this.shotStart=-1;
      if(!this.active)this.stopWatching();
      if(created&&this.active&&generation===this.generation){
        this.shotExpiry=setTimeout(()=>{if(this.generation===generation)this.stop().catch(()=>{});},8000);
      }
    }
  }
  private shortcutReady():boolean{
    return shortcutWindowReady(this.shotStart,this.uptime(),this.lastBackground,AppStorage.get<boolean>('captureAppForeground')!==false);
  }
  private reportShortcut(message:string):void{AppStorage.setOrCreate('lastQuickResult',message);}
  private inbox:CaptureInboxStore|undefined;
  private namespace:string='';
  private ball:CaptureBallPort|undefined;
  private caption:BallCaption|undefined;
  private foregroundEpoch:number=0;
  private review:BallReviewGuard=new BallReviewGuard();
  private posted:CaptureIdentity|undefined;
  private policy:BallReviewPolicy|undefined;
  private screenEvents:commonEventManager.CommonEventSubscriber|undefined;
  private summaryVisible:boolean=false;
  private clearSummary():void{
    this.review.dismiss();
    if(this.summaryVisible){
      this.summaryVisible=false;
      this.caption?.show('',false).catch(()=>{});
    }
  }
  // The ID comes only from this process after a click on our own system ball.
  // It is never accepted from external Want parameters.
  takeBallReview(namespace:string):BallSelection{
    if(this.namespace!==namespace)return {id:''};
    const id=this.review.consume(this.uptime());
    if(id!==POSTED_SELECTION)return {id:id};
    const posted=this.posted;this.posted=undefined;
    return {id:'',posted:posted};
  }
  private watchScreen(generation:number):void{
    try{
      const subscriber=commonEventManager.createSubscriberSync({events:[
        commonEventManager.Support.COMMON_EVENT_SCREEN_OFF,commonEventManager.Support.COMMON_EVENT_SCREEN_LOCKED]});
      commonEventManager.subscribe(subscriber,(err,event)=>{
        if(generation!==this.generation)return;
        this.foregroundEpoch++;
        this.posted=undefined;this.review.clear();this.clearSummary();
        if(err)this.stopWatching();
      });
      this.screenEvents=subscriber;
    }catch{this.screenEvents=undefined;}
  }
  private stopWatching():void{
    const subscriber=this.screenEvents;this.screenEvents=undefined;
    if(subscriber)try{commonEventManager.unsubscribe(subscriber);}catch{}
  }
  ballVisibilityChanged(foreground:boolean):void{
    if(!foreground)this.lastBackground=this.uptime();
    if(foreground)this.foregroundEpoch++;
    if(!this.checkBallTime())return;
    if(foreground)this.clearSummary();
    this.caption?.setVisible(!foreground||deviceInfo.sdkApiVersion<24);
  }
  private tapGuard:CaptureTapGuard=new CaptureTapGuard();
  private busy:boolean=false;
  private active:boolean=false;
  private stopped:boolean=false;
  private expires:number=-1;
  private startedAt:number=-1;
  private options:BallOptions=ballOptions(false,10,false);
  protected uptime():number{return systemDateTime.getUptime(systemDateTime.TimeType.STARTUP);}
  checkBallTime():boolean{
    if(!this.active)return false;
    if(!ballExpired(this.startedAt,this.uptime(),this.options.minutes))return true;
    this.stop().catch(()=>{});
    return false;
  }
  private scheduled:number=-1;
  private arming:boolean=false;
  private delayRequest:number=-1;
  private generation:number=0;
  private session:CaptureSession|undefined;
  private sessionStore:CaptureSessionStore|undefined;
  private watchdog:number=-1;
  async bind(context:common.Context,namespace:string):Promise<void>{
    // Ability recreation must read the durable queue again, including the same space.
    await this.stop();AppStorage.setOrCreate('captureBallState','');const inbox=new CaptureInboxStore();await inbox.open(context,namespace);
    this.inbox=inbox;this.namespace=namespace;this.previousMatch=undefined;this.reportShortcut('');
    const journal=new CaptureSessionStore();this.sessionStore=journal;
    try{this.session=await journal.open(context,namespace);AppStorage.setOrCreate('captureSessionState',this.session?captureSessionText(this.session):'');}
    catch{this.session=undefined;AppStorage.setOrCreate('captureSessionState','上次任务状态无法恢复，没有自动截屏；已有待核对仍保留');}
    AppStorage.setOrCreate('captureTaskActive',false);
    // The persisted, space-scoped queue is the sole source of captured receipts.
    this.changedQueue();
  }
  pending(excluding:string=''):CaptureItem|undefined{return this.inbox?.first(excluding);}
  pendingItems(namespace:string):CaptureItem[]{return this.namespace===namespace&&this.inbox?this.inbox.snapshot():[];}
  selected(namespace:string,expected:CaptureItem):CaptureItem{
    if(this.namespace!==namespace||!this.inbox)throw new Error('已切换空间，请重新选择');
    return this.inbox.selected(expected);
  }
  private changedQueue():void{
    AppStorage.setOrCreate('captureQueueRevision',(AppStorage.get<number>('captureQueueRevision')||0)+1);
  }
  pendingCount():number{return this.inbox?.count()||0;}
  async acknowledge(id:string):Promise<void>{
    const inbox=this.inbox;
    if(!inbox)return;
    await inbox.remove(id);
    if(inbox!==this.inbox)return;
    this.changedQueue();
    if(this.pendingCount()===0&&this.session?.phase==='ready')await this.finishSession('reviewed');
  }
  async acknowledgeSelected(namespace:string,items:CaptureItem[]):Promise<void>{
    const inbox=this.inbox;
    if(this.namespace!==namespace||!inbox)throw new Error('已切换空间，请重新核对');
    await inbox.removeSelected(items);
    if(inbox!==this.inbox)return;
    this.changedQueue();
    if(this.pendingCount()===0&&this.session?.phase==='ready')await this.finishSession('reviewed');
  }
  private async publish(receipt:Receipt,generation:number,ledgerID:string):Promise<void>{
    if(generation!==this.generation)return;
    if(!this.inbox)throw new Error('待核对空间尚未加载，没有保存识别结果');
    await this.inbox.add(receipt,ledgerID);
    if(generation!==this.generation)return;
    this.changedQueue();
  }
  async access(context:common.UIAbilityContext):Promise<CaptureAccess> {
    const at=abilityAccessCtrl.createAtManager();
    let capture=false,ball=false,supported=false;
    // UIAbility context metadata can carry a stale/empty token. Query the running
    // app itself, including after the permission dialog returns.
    try{capture=at.getSelfPermissionStatus('ohos.permission.CUSTOM_SCREEN_CAPTURE')===abilityAccessCtrl.PermissionStatus.GRANTED;}catch{}
    try{ball=at.getSelfPermissionStatus('ohos.permission.USE_FLOAT_BALL')===abilityAccessCtrl.PermissionStatus.GRANTED;}catch{}
    try{if(deviceInfo.sdkApiVersion>=21){supported=(await import('@ohos.window.floatingBall')).default.isFloatingBallEnabled();}}catch{}
    return {api:deviceInfo.sdkApiVersion,captureGranted:capture,ballGranted:ball,ballSupported:supported};
  }
  async requestCapture(context:common.UIAbilityContext):Promise<CaptureAccess> {
    if(deviceInfo.sdkApiVersion<21)throw new Error('手机直接截屏需要 API 21 及以上，请使用截图分享或相册识别');
    try{const result=await abilityAccessCtrl.createAtManager().requestPermissionsFromUser(context,['ohos.permission.CUSTOM_SCREEN_CAPTURE']);diagnostics.record('screen_capture',result.authResults[0]===0?'ok':'cancelled',0,0);}
    catch(e){diagnostics.record('screen_capture','failed',0,0,(e as CaptureError).code||0);throw new Error('当前签名或系统不允许申请截屏权限，请使用截图分享或相册识别');}
    const state=await this.access(context);if(!state.captureGranted)throw new Error('未获截屏授权，本次没有截图');return state;
  }
  async capture(context:common.UIAbilityContext):Promise<Receipt> {
    if(this.busy)throw new Error('正在识别，请稍后');
    const generation=this.generation,epoch=this.foregroundEpoch;
    this.busy=true;let pixels:image.PixelMap|undefined;const start=Date.now();let stage='access';let issue='';
    try{
      const state=await this.access(context);if(state.api<21||!state.captureGranted)throw new Error('当前设备未具备截屏能力或权限，本次没有截图');
      const options:screenshot.CaptureOption={displayId:0};
      stage='window';if(this.ball){const id=await this.ball.windowID();if(id>0)options.blackWindowIds=[id];}
      // Closing the ball, switching books or coming back while querying the window must cancel before the frame.
      if(generation!==this.generation||epoch!==this.foregroundEpoch||(this.active&&!this.checkBallTime())||
        AppStorage.get<boolean>('captureAppForeground')!==false)throw new Error('截屏已取消');
      if(this.oneShot&&!this.shortcutReady())throw new Error('窗口已变化');
      stage='capture';pixels=await screenshot.capture(options);
      diagnostics.stage('stage_capture',start);let lap=Date.now();
      stage='recognize';const receipt=await recognizeScreenFrame(pixels);
      diagnostics.stage('stage_ocr',lap);lap=Date.now();stage='receipt';issue=captureReceiptIssue(receipt);if(issue){issue=captureHint(issue);throw new Error(issue);}
      await attachCaptureEvidence(receipt);
      // Unlike image bytes, transaction evidence is stable when the status-bar clock changes.
      if(!receipt.externalKey){const md=cryptoFramework.createMd('SHA256');await md.update({data:new util.TextEncoder().encodeInto(captureIdentityText(receipt))});const hash=await md.digest();receipt.externalKey='SCREEN_CAPTURE:'+Array.from(hash.data).map((v:number)=>v.toString(16).padStart(2,'0')).join('');}
      diagnostics.stage('stage_review',lap);diagnostics.record('screen_capture','ok',Date.now()-start,1);
      if(context.applicationInfo?.debug)hilog.info(0x0000,'GuizhangCapture','recognized ms=%{public}d',Date.now()-start);
      return receipt;
    }catch(e){const code=(e as CaptureError).code||0;diagnostics.record('screen_capture','failed',Date.now()-start,0,code);hilog.warn(0x0000,'GuizhangCapture','failed stage=%{public}s code=%{public}d ms=%{public}d',stage,code,Date.now()-start);throw new CaptureAttemptError(stage,code,issue);}
    finally{try{if(pixels)await pixels.release();}catch{}this.busy=false;}
  }
  async schedule(context:common.UIAbilityContext,seconds:number=5,ledgerID:string=''):Promise<void>{
    if(![5,10,20,60].includes(seconds))throw new Error('请选择 5、10、20 或 60 秒');
    if(this.scheduled>=0||this.busy||this.arming||this.active||this.session?.phase==='waiting'||this.session?.phase==='recognizing')throw new Error('已有截屏任务或闪控球，请先结束再开始');
    if(!this.inbox||!this.sessionStore)throw new Error('待核对空间尚未加载');
    if(this.inbox.count()>=5)throw new Error('已有 5 笔待核对，请先处理；本次没有截屏');
    this.arming=true;const generation=++this.generation;
    try{
      const access=await this.access(context);if(generation!==this.generation)return;
      if(access.api<21||!access.captureGranted)throw new Error('请先在系统授权截屏，本次没有开始');
      const delay=backgroundTaskManager.requestSuspendDelay('完成用户主动发起的单次账单截屏识别',()=>{if(generation===this.generation)this.expireScheduled();});
      if(generation!==this.generation){try{backgroundTaskManager.cancelSuspendDelay(delay.requestId);}catch{}return;}
      this.delayRequest=delay.requestId;
      this.session=newCaptureSession(util.generateRandomUUID(true),Date.now(),seconds,delay.actualDelayTime);
      // Persist before arming. A killed process never silently resumes capture.
      await this.sessionStore.save(this.session);if(generation!==this.generation)return;
      AppStorage.setOrCreate('captureTaskActive',true);
      AppStorage.setOrCreate('captureSessionState','请切到目标账单，'+seconds+' 秒后仅截取一次');
      diagnostics.record('capture_schedule','ok',0,1);
      this.watchdog=setTimeout(()=>{if(generation===this.generation)this.expireScheduled();},Math.max(0,this.session.expiresAt-Date.now()));
      this.scheduled=setTimeout(()=>{this.scheduled=-1;this.runScheduled(context,generation,ledgerID).catch(()=>{});},Math.max(0,this.session.dueAt-Date.now()));
    }catch(e){
      if(generation===this.generation){this.releaseDelay();await this.finishSession('failed','failed');AppStorage.setOrCreate('captureSessionState',(e as Error).message||'本次截屏任务未能开始，没有读取画面');diagnostics.record('capture_schedule','failed',0,0,(e as CaptureError).code||0);}
      throw e as Error;
    }finally{this.arming=false;}
  }
  private async finishSession(phase:CapturePhase,reason:string=''):Promise<void>{
    AppStorage.setOrCreate('captureTaskActive',phase==='waiting'||phase==='recognizing');
    if(!this.session)return;
    this.session={schema:1,id:this.session.id,phase:phase,startedAt:this.session.startedAt,dueAt:this.session.dueAt,expiresAt:this.session.expiresAt,reason:reason};
    AppStorage.setOrCreate('captureSessionState',captureSessionText(this.session));
    try{await this.sessionStore?.save(this.session);}catch{diagnostics.record('capture_schedule','failed',0,0,1);}
  }
  private async runScheduled(context:common.UIAbilityContext,generation:number,ledgerID:string):Promise<void>{
    if(generation!==this.generation||!this.session)return;
    const issue=captureStartIssue(this.session,Date.now(),AppStorage.get<boolean>('captureAppForeground')!==false);
    if(issue){await this.finishSession('cancelled',issue);if(generation===this.generation)this.releaseDelay();diagnostics.record('capture_schedule','cancelled',0,0,issue==='foreground'?2:3);return;}
    try{
      await this.finishSession('recognizing');if(generation!==this.generation)return;
      const receipt=await this.capture(context);if(generation!==this.generation)return;
      if(!this.session||Date.now()>=this.session.expiresAt){this.expireScheduled();return;}
      await this.publish(receipt,generation,ledgerID);if(generation!==this.generation)return;
      await this.finishSession('ready');diagnostics.record('capture_pending','ok',0,1);
    }catch(e){if(generation===this.generation){await this.finishSession('failed','failed');AppStorage.setOrCreate('captureSessionState',(e as Error).message||'截屏未完成，没有入账');}}
    finally{if(generation===this.generation)this.releaseDelay();}
  }
  private releaseDelay():void{
    if(this.watchdog>=0){clearTimeout(this.watchdog);this.watchdog=-1;}
    const id=this.delayRequest;this.delayRequest=-1;if(id>=0)try{backgroundTaskManager.cancelSuspendDelay(id);}catch{}
  }
  private expireScheduled():void{
    this.generation++;if(this.scheduled>=0){clearTimeout(this.scheduled);this.scheduled=-1;}this.releaseDelay();
    this.finishSession('interrupted','expired').catch(()=>{});diagnostics.record('capture_schedule','cancelled',0,0,4);
  }
  cancelScheduled():void{
    this.generation++;if(this.scheduled>=0){clearTimeout(this.scheduled);this.scheduled=-1;}this.releaseDelay();
    if(this.session&&(this.session.phase==='waiting'||this.session.phase==='recognizing')){
      this.finishSession('cancelled','cancelled').catch(()=>{});diagnostics.record('capture_schedule','cancelled');
    }
  }
  async start(context:common.UIAbilityContext,minutes:number=10,single:boolean=false,policy?:BallReviewPolicy):Promise<void> {
    const options=ballOptions(context.applicationInfo?.debug===true,minutes,single);
    if(this.active)throw new Error('闪控球已经开启');
    if(this.busy||this.arming||this.scheduled>=0||this.session?.phase==='waiting'||this.session?.phase==='recognizing')throw new Error('已有截屏任务，请先结束');
    if(!this.inbox)throw new Error('待核对空间尚未加载');
    this.arming=true;const generation=++this.generation;
    try{
    const access=await this.access(context);if(generation!==this.generation)return;
    if(!access.ballGranted||!access.captureGranted||!access.ballSupported||access.api<21)throw new Error('闪控球或截屏尚未获系统授权，请使用截图分享；不会启用后台监视');
    const ball=await this.createBall(context);
    if(generation!==this.generation){try{await ball.close();}catch{}return;}
    this.ball=ball;this.stopped=false;this.options=options;
    this.tapGuard.reset();
    try{
      ball.listen(()=>{
        if(!this.oneShot&&this.ball===ball&&generation===this.generation&&!this.busy&&!this.stopped&&this.checkBallTime())
          this.handleTap(context,ball).catch(()=>{});
      },()=>{if(this.ball===ball&&generation===this.generation)this.stop().catch(()=>{});});
      await ball.start(options.single);
      if(generation!==this.generation){try{await ball.close();}catch{}return;}
      this.startedAt=this.uptime();this.active=true;
      this.policy=policy;this.review.clear();
      if(policy?.details)this.watchScreen(generation);
      this.caption=new BallCaption(async(message:string,title:string)=>{
        if(this.ball!==ball||generation!==this.generation||!this.checkBallTime())return;
        if(!message){this.review.dismiss();this.summaryVisible=false;}
        try{await ball.update(message,title);}
        catch(e){
          diagnostics.record('capture_ball','failed',0,0,(e as CaptureError).code||1);
          if(generation!==this.generation||ball!==this.ball)return;
          if(!message){await this.stop();return;}
          if(title!=='归账'){
            try{if(this.posted)await ball.update('已记过·点按查看');else await ball.update('点按核对','账单待核对');}
            catch{this.review.dismiss();this.summaryVisible=false;await this.stop();}
          }
        }
      },()=>this.uptime());
      this.ballVisibilityChanged(AppStorage.get<boolean>('captureAppForeground')!==false);
      AppStorage.setOrCreate('captureBallActive',true);
      AppStorage.setOrCreate('captureBallState',(options.single?'单击':'双击')+'闪控球识别账单，核对后才入账');
      if(options.minutes>0){
        this.expires=setTimeout(()=>{
          if(this.ball===ball&&generation===this.generation)this.stop().catch(()=>{});
        },options.minutes*60000);
      }
    }catch(e){if(generation===this.generation)await this.stop();throw e as Error;}
    }finally{this.arming=false;}
  }
  protected async createBall(context:common.UIAbilityContext):Promise<CaptureBallPort>{return new SystemCaptureBall(await (await import('@ohos.window.floatingBall')).default.create({context:context}));}
  private async ballFeedback(ball:CaptureBallPort,message:string,generation:number,processing:boolean=false):Promise<void>{
    if(this.stopped||generation!==this.generation||this.ball!==ball)return;
    AppStorage.setOrCreate('captureBallState',message);
    if(!processing)this.reportShortcut(message);
    await this.caption?.show(ballStatusCaption(message),processing);
  }
  private async handleTap(context:common.UIAbilityContext,ball:CaptureBallPort,direct:boolean=false):Promise<void> {
    const generation=this.generation;
    const clicked=this.uptime(),epoch=this.foregroundEpoch;
    if(AppStorage.get<boolean>('captureAppForeground')!==false)return;
    const intent=this.review.tap(clicked);
    if(intent==='ignore')return;
    if(intent==='review'){
      try{
        await ball.restore();
      }catch{
        if(generation!==this.generation)return;
        this.review.failed();this.summaryVisible=false;
        const posted=!!this.posted;this.posted=undefined;
        await this.ballFeedback(ball,posted?'请回归账查看':'已保存待核对，请返回归账',generation);
      }
      return;
    }
    if(!direct&&this.shotExpiry>=0)return;
    const action=this.tapGuard.tap(clicked,{foreground:AppStorage.get<boolean>('captureAppForeground')!==false,pending:this.pendingCount()},direct||this.options.single);
    if(action.kind==='ignored')return;
    if(action.kind!=='capture'){await this.ballFeedback(ball,action.message,generation);return;}
    this.previousMatch=undefined;this.posted=undefined;
    // The guard already owns the task. Even an asynchronous window update cannot admit a second capture.
    try{
      await this.ballFeedback(ball,action.message,generation,true);
      if(this.stopped||generation!==this.generation||!this.tapGuard.current(action.token)||!this.checkBallTime())return;
      if(epoch!==this.foregroundEpoch||this.uptime()-clicked>1500||AppStorage.get<boolean>('captureAppForeground')!==false){await this.ballFeedback(ball,'请先切到支付账单详情',generation);return;}
      const receipt=await this.capture(context);
      if(this.stopped||generation!==this.generation||!this.checkBallTime()||epoch!==this.foregroundEpoch)return;
      if(this.policy?.saved(receipt)){
        if(AppStorage.get<boolean>('captureAppForeground')!==false)return;
        this.rememberMatch(receipt,this.policy.ledgerID||'');
        this.posted=captureIdentity(receipt);
        this.summaryVisible=true;
        this.reportShortcut('这笔已记过，可查看原单');
        AppStorage.setOrCreate('captureBallState','这笔已记过，点按闪控球查看原单');
        await this.caption?.show('点按查看',false,'这笔已记过');
        if(this.summaryVisible&&generation===this.generation&&epoch===this.foregroundEpoch&&this.ball===ball&&this.checkBallTime())
          this.review.present(POSTED_SELECTION,this.uptime());
        return;
      }
      const previous=pendingMatch(this.inbox?.snapshot()||[],receipt);
      const book=this.policy?.ledgerID||'';
      if(previous&&book&&previous.ledgerID!==book){
        await this.ballFeedback(ball,previous.ledgerID?'请在原账本核对':'请返回确认账本',generation);return;
      }
      if(!previous)await this.publish(receipt,generation,book);
      if(this.stopped||generation!==this.generation||epoch!==this.foregroundEpoch||!this.checkBallTime()||
         AppStorage.get<boolean>('captureAppForeground')!==false)return;
      const item=pendingMatch(this.inbox?.snapshot()||[],receipt);
      if(!item||this.policy?.saved(item.receipt)){await this.ballFeedback(ball,'请返回归账核对',generation);return;}
      const similar=this.policy?.similar?.(item.receipt)===true;
      const details=!similar&&this.policy?.details===true&&!!this.screenEvents;
      let category='';
      if(details&&this.policy)try{category=this.policy.category(item.receipt);}catch{}
      const summary=receiptBallSummary(item.receipt,category,!!previous,details);
      diagnostics.record('capture_ball','ok',0,1);
      this.reportShortcut(similar?'疑似重复，请核对原单':previous?'已有待核对，未重复添加':'已识别，返回归账核对');
      AppStorage.setOrCreate('captureBallState',similar?'疑似重复，已保留待核对':'已识别，点按闪控球核对');
      this.summaryVisible=true;
      await this.caption?.show(similar?'点按核对':summary.content,false,similar?'疑似重复':summary.title);
      if(this.summaryVisible&&generation===this.generation&&epoch===this.foregroundEpoch&&this.ball===ball&&this.checkBallTime())
        this.review.present(item.id,this.uptime());
    }catch(e){
      if(!this.stopped&&generation===this.generation){diagnostics.record('capture_ball','failed',0,0,(e as CaptureError).code||0);await this.ballFeedback(ball,e instanceof CaptureAttemptError?e.message:'未完成，请返回归账核对',generation);}
    }finally{this.tapGuard.finish(action.token);}
  }
  async stop():Promise<void>{
    if(this.shotExpiry>=0){clearTimeout(this.shotExpiry);this.shotExpiry=-1;}
    this.stopWatching();this.policy=undefined;this.posted=undefined;this.review.clear();this.summaryVisible=false;
    this.caption?.close();this.caption=undefined;
    this.cancelScheduled();this.tapGuard.reset();this.stopped=true;this.active=false;this.startedAt=-1;AppStorage.setOrCreate('captureBallActive',false);if(this.expires>=0){clearTimeout(this.expires);this.expires=-1;}AppStorage.setOrCreate('captureBallState','');const ball=this.ball;this.ball=undefined;if(ball){try{await ball.close();}catch{}}}
}
export const quickCapture=new QuickCapture();
