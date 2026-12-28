import { liveViewManager } from '@kit.LiveViewKit';
import { wantAgent, WantAgent } from '@kit.AbilityKit';
import { deviceInfo } from '@kit.BasicServicesKit';
import { util } from '@kit.ArkTS';
import { Draft, parseMoney } from '../core/Ledger';
import { liveViewFailure, ReviewCardGuard } from '../core/QuickCapture';
import { LiveReport, liveResultFailure, safeLiveReport, receiptCardPublicCopy } from '../core/LiveViewReport';
import { diagnostics } from './Diagnostics';

interface LiveError {code?:number;}
/** Real Live View Kit adapter. No fake island and no unrelated TAXI/TIMER entitlement. */
export class ReceiptLiveView {
  lastFailureCode:number=0;lastStage:string='';lastErrorMessage:string='';
  private report:LiveReport={stage:'preflight',api:deviceInfo.sdkApiVersion,enabled:-1,code:0,resultCode:-1,queryCode:0,registered:false,outcome:'pending'};
  private publish(outcome:'ok'|'failed'|'cancelled'):void{this.report.outcome=outcome;const safe=safeLiveReport(this.report);AppStorage.setOrCreate('receiptCardState',JSON.stringify(safe));diagnostics.record('live_view',outcome,0,0,safe.code,safe);}
  private current:liveViewManager.LiveView|undefined;
  private guard:ReviewCardGuard=new ReviewCardGuard();
  private token:string='';
  private draftText:string='';
  private expiresAt:number=0;
  private timer:number=-1;
  private changing:boolean=false;
  private generation:number=0;
  private probing:boolean=false;
  async probe():Promise<void>{await this.show({id:'capability-probe',amount:'0.01',direction:'EXPENSE',merchant:'System capability probe',note:'',occurredAt:Date.now(),accountID:'probe',categoryID:'',ledgerID:'probe',externalKey:''},'','probe',true);}
  matchesProbe(token:string):boolean{return this.probing&&!!this.current&&this.guard.matches(token,this.draftText,Date.now());}
  async status():Promise<string>{
    if(deviceInfo.sdkApiVersion<24)return '安全到期处理需要 API 24 及以上；当前继续使用应用内核对';
    try{return await liveViewManager.isLiveViewEnabled()?'系统开关已开启，具体导入场景权益仍需创建时核验':'系统实况窗未开启或权益不可用';}
    catch(e){return liveViewFailure((e as LiveError).code||0);}
  }
  private async agent(action:string,token:string,request:number):Promise<WantAgent>{
    return wantAgent.getWantAgent({wants:[{bundleName:'cn.guizhang.ledger',abilityName:'EntryAbility',parameters:{receiptCardAction:action,receiptCardToken:token}}],actionType:wantAgent.OperationType.START_ABILITY,requestCode:request,actionFlags:[wantAgent.WantAgentFlags.CONSTANT_FLAG]});
  }
  async show(draft:Draft,category:string,reviewOptions:string,probe:boolean=false):Promise<void>{
    if(this.changing)throw new Error('实况窗正在更新，请稍后');
    if(deviceInfo.sdkApiVersion<24)throw new Error('当前系统不支持本功能的安全到期处理，请在应用内核对');
    if(!draft.merchant||!draft.accountID||!draft.occurredAt||parseMoney(draft.amount)<=0)throw new Error('请先核对金额、商户、账户和时间，再显示实况窗');
    this.lastFailureCode=0;this.lastErrorMessage='';this.changing=true;let generation=-1;
    try{
      await this.stop();generation=this.generation;this.report={stage:'preflight',api:deviceInfo.sdkApiVersion,enabled:-1,code:0,resultCode:-1,queryCode:0,registered:false,outcome:'pending'};this.lastStage='preflight';
      this.report.enabled=await liveViewManager.isLiveViewEnabled()?1:0;
      if(!this.report.enabled){this.lastFailureCode=1003500004;throw new Error(liveViewFailure(this.lastFailureCode));}
      const token=util.generateRandomUUID(true);const id=Math.floor(Math.random()*2147483000)+1;
      this.lastStage='want_agent';this.report.stage='want_agent';const review=await this.agent(probe?'probe':'review',token,id);const confirm=await this.agent(probe?'probe':'confirm',token,id+1);
      const live:liveViewManager.LiveView={id:id,event:'PROGRESS',sequence:1,isMute:true,subEvent:'IMPORT',liveViewData:{primary:{title:'账单截图导入 · 待核对',content:[{text:'1 pending receipt'}],keepTime:0,aliveTime:120,clickAction:review,extensionData:{text:'核对账单',clickAction:review},layoutData:{layoutType:liveViewManager.LayoutType.LAYOUT_TYPE_PROGRESS,progress:50,indicatorType:liveViewManager.IndicatorType.INDICATOR_TYPE_UNDISPLAYED,color:'#FF2868D8',backgroundColor:'#FFE5EAF3',lineType:liveViewManager.LineType.LINE_TYPE_NORMAL_SOLID_LINE,indicatorIcon:'live-receipt.png',nodeIcons:['live-receipt.png','live-receipt.png','live-receipt.png'],serviceButtons:[{name:'修改',clickAction:review},{name:'确认入账',clickAction:confirm}],isServiceButtonsDisplayed:true}},capsule:{type:liveViewManager.CapsuleType.CAPSULE_TYPE_TEXT,status:1,backgroundColor:'#FF2868D8',icon:'live-receipt.png',title:'待确认',content:'1',isContentDisplayed:true}}};
      if(generation!==this.generation)throw new Error('Card creation cancelled');
      const copy=receiptCardPublicCopy(probe);live.liveViewData.primary.title=copy[0];live.liveViewData.primary.content=[{text:copy[1]}];
      if(probe){live.liveViewData.primary.extensionData={text:'查看设置',clickAction:review};live.liveViewData.primary.layoutData={layoutType:liveViewManager.LayoutType.LAYOUT_TYPE_DEFAULT,serviceButtons:[{name:'查看设置',clickAction:review},{name:'结束检查',clickAction:confirm}],isServiceButtonsDisplayed:true};}
      (live.liveViewData.capsule as liveViewManager.TextCapsule).title=copy[2];(live.liveViewData.capsule as liveViewManager.TextCapsule).content=copy[3];
      if(deviceInfo.sdkApiVersion>=26)live.lifeCycleMode=liveViewManager.LifeCycleMode.AUTO_STOP_WHEN_APP_TERMINATE;
      this.lastStage='start_live_view';this.report.stage='start_live_view';const result=await liveViewManager.startLiveView(live);this.report.resultCode=result.resultCode;
      if(generation!==this.generation){try{live.sequence=2;await liveViewManager.stopLiveView(live);}catch{}throw new Error('Card creation cancelled');}
      if(result.resultCode!==0){try{live.sequence=2;await liveViewManager.stopLiveView(live);}catch{}throw new Error(liveResultFailure(result.resultCode));}
      this.report.stage='query_live_view';try{const active=await liveViewManager.getActiveLiveView(id);this.report.registered=active.id===id;}catch(e){this.report.queryCode=(e as LiveError).code||0;}
      if(generation!==this.generation){try{live.sequence=2;await liveViewManager.stopLiveView(live);}catch{}throw new Error('Card creation cancelled');}
      this.current=live;this.probing=probe;this.token=token;this.draftText=JSON.stringify([draft,reviewOptions]);this.guard.arm(token,this.draftText,Date.now());this.expiresAt=Date.now()+120000;
      this.timer=setTimeout(()=>{this.stop().catch(()=>{});},120000);this.report.stage='accepted';this.publish('ok');
    }catch(e){const code=(e as LiveError).code||this.lastFailureCode;this.lastFailureCode=code;this.report.code=code;this.lastErrorMessage=(e as Error).message||'';this.publish(generation!==this.generation?'cancelled':'failed');if(code)throw new Error(liveViewFailure(code));throw e as Error;}
    finally{this.changing=false;}
  }
  matches(token:string,draft:Draft,reviewOptions:string):boolean{return !this.probing&&!!this.current&&this.guard.matches(token,JSON.stringify([draft,reviewOptions]),Date.now());}
  async stop():Promise<void>{
    this.generation++;this.probing=false;this.guard.clear();this.token='';this.draftText='';this.expiresAt=0;if(this.timer>=0){clearTimeout(this.timer);this.timer=-1;}
    const current=this.current;this.current=undefined;if(current){this.report.stage='stop_live_view';current.sequence=(current.sequence||1)+1;try{const result=await liveViewManager.stopLiveView(current);this.report.resultCode=result.resultCode;this.report.code=0;this.report.registered=false;this.report.stage='stopped';this.publish(result.resultCode===0?'ok':'failed');}catch(e){this.report.code=(e as LiveError).code||0;this.publish('failed');}}
  }
}
export const receiptLiveView=new ReceiptLiveView();
