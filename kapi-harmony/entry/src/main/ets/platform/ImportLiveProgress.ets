import { liveViewManager } from '@kit.LiveViewKit';
import { wantAgent } from '@kit.AbilityKit';
import { deviceInfo } from '@kit.BasicServicesKit';
import { LiveReport, safeLiveReport } from '../core/LiveViewReport';
import { diagnostics } from './Diagnostics';
interface LiveFailure {code?:number;}
/** An actual, user-selected multi-image task only. No static receipt reminder or artificial delay. */
export class ImportLiveProgress {
  private current:liveViewManager.LiveView|undefined;
  private generation:number=0;
  private total:number=0;
  private done:number=0;
  private lastUpdate:number=0;
  private timer:number=-1;
  private report:LiveReport|undefined;

  private publish(report:LiveReport):void {
    const safe=safeLiveReport(report);
    AppStorage.setOrCreate('importProgressReport',JSON.stringify(safe));
    if(safe.outcome==='pending')return;
    diagnostics.record('import_progress',safe.outcome,0,this.total,safe.code,safe);
  }
  private async close(live:liveViewManager.LiveView,report?:LiveReport):Promise<void>{
    const generation=this.generation;
    let code=0,resultCode=-1;
    try{
      live.sequence=(live.sequence||0)+1;
      resultCode=(await liveViewManager.stopLiveView(live)).resultCode;
    }catch(e){code=(e as LiveFailure).code||0;}
    if(!report||generation!==this.generation){
      // Closing a stale/failed request must never overwrite its original failure.
      if(resultCode!==0)diagnostics.record('import_progress','failed',0,0,code);
      return;
    }
    report.stage=resultCode===0?'stopped':'stop_live_view';
    report.outcome=resultCode===0?'ok':'failed';
    report.registered=false;report.code=code;report.resultCode=resultCode;
    this.publish(report);
  }
  private async readBack(id:number,generation:number,report:LiveReport):Promise<void>{
    let registered=false,queryCode=0;
    try{registered=(await liveViewManager.getActiveLiveView(id)).id===id;}
    catch(e){queryCode=(e as LiveFailure).code||0;}
    if(generation!==this.generation||this.current?.id!==id)return;
    report.registered=registered;report.queryCode=queryCode;
    report.stage='accepted';report.outcome='ok';
    this.publish(report);
  }
  async begin(total:number):Promise<boolean>{
    // Capture the generation before yielding so simultaneous starts cannot share it.
    const generation=this.generation+1;
    await this.stop();
    if(generation!==this.generation||!Number.isInteger(total)||total<2||total>10)return false;
    const report:LiveReport={stage:'preflight',api:deviceInfo.sdkApiVersion,enabled:-1,code:0,
      resultCode:-1,queryCode:0,registered:false,outcome:'pending'};
    this.report=report;this.total=total;this.done=0;
    this.publish(report);
    try{
      if(report.api<24){report.outcome='failed';this.publish(report);return false;}
      report.enabled=await liveViewManager.isLiveViewEnabled()?1:0;
      if(generation!==this.generation)return false;
      if(!report.enabled){report.outcome='failed';this.publish(report);return false;}
      report.stage='want_agent';
      const id=Math.floor(Math.random()*2147483000)+1;
      const open=await wantAgent.getWantAgent({wants:[{bundleName:'cn.guizhang.ledger',abilityName:'EntryAbility'}],actionType:wantAgent.OperationType.START_ABILITY,requestCode:id,actionFlags:[wantAgent.WantAgentFlags.CONSTANT_FLAG]});
      if(generation!==this.generation)return false;
      const live:liveViewManager.LiveView={id:id,event:'PROGRESS',subEvent:'IMPORT',sequence:1,isMute:true,liveViewData:{primary:{title:'持仓截图识别中',content:[{text:'已处理 0 / '+total+' 张'}],keepTime:0,aliveTime:120,clickAction:open,layoutData:{layoutType:liveViewManager.LayoutType.LAYOUT_TYPE_PROGRESS,progress:0,indicatorType:liveViewManager.IndicatorType.INDICATOR_TYPE_UNDISPLAYED,color:'#FF2868D8',backgroundColor:'#FFE5EAF3',lineType:liveViewManager.LineType.LINE_TYPE_NORMAL_SOLID_LINE,indicatorIcon:'live-receipt.png',nodeIcons:['live-receipt.png','live-receipt.png','live-receipt.png'],serviceButtons:[{name:'返回应用',clickAction:open}],isServiceButtonsDisplayed:true}},capsule:{type:liveViewManager.CapsuleType.CAPSULE_TYPE_TEXT,status:1,backgroundColor:'#FF2868D8',icon:'live-receipt.png',title:'识别中',content:'0/'+total,isContentDisplayed:true}}};
      if(deviceInfo.sdkApiVersion>=26)live.lifeCycleMode=liveViewManager.LifeCycleMode.AUTO_STOP_WHEN_APP_TERMINATE;
      report.stage='start_live_view';
      report.resultCode=(await liveViewManager.startLiveView(live)).resultCode;
      if(generation!==this.generation){await this.close(live);return false;}
      if(report.resultCode!==0){
        report.outcome='failed';this.publish(report);
        await this.close(live);return false;
      }
      this.current=live;this.lastUpdate=Date.now();
      this.timer=setTimeout(()=>{if(generation===this.generation)this.stop().catch(()=>{});},120000);
      report.stage='query_live_view';this.publish(report);
      // The readback is diagnostic. Never wait for it before running OCR.
      this.readBack(id,generation,report).catch(()=>{});
      return true;
    }catch(e){
      if(generation===this.generation){
        report.code=(e as LiveFailure).code||0;report.outcome='failed';this.publish(report);
      }
      return false;
    }
  }
  async advance(done:number):Promise<void>{
    const live=this.current;if(!live||!Number.isInteger(done)||done<=this.done||done>this.total)return;
    this.done=done;if(done===this.total){await this.stop();return;}
    if(Date.now()-this.lastUpdate<1000)return;this.lastUpdate=Date.now();
    const generation=this.generation;live.sequence=(live.sequence||0)+1;live.liveViewData.primary.content=[{text:'已处理 '+done+' / '+this.total+' 张'}];
    const layout=live.liveViewData.primary.layoutData as liveViewManager.ProgressLayout;
    layout.progress=Math.floor(done*100/this.total);
    const capsule=live.liveViewData.capsule as liveViewManager.TextCapsule;capsule.content=done+'/'+this.total;
    let code=0,resultCode=-1;
    try{resultCode=(await liveViewManager.updateLiveView(live)).resultCode;}
    catch(e){code=(e as LiveFailure).code||0;}
    if(generation!==this.generation||resultCode===0)return;
    const report=this.report;
    if(report){
      report.stage='update_live_view';report.outcome='failed';report.registered=false;
      report.code=code;report.resultCode=resultCode;this.publish(report);
    }
    await this.stop();
  }
  async stop():Promise<void>{
    this.generation++;
    if(this.timer>=0){clearTimeout(this.timer);this.timer=-1;}
    const live=this.current,report=this.report;
    this.current=undefined;this.report=undefined;this.done=0;this.total=0;
    if(live)await this.close(live,report?.outcome==='failed'?undefined:report);
    else if(report?.outcome==='pending'){report.outcome='cancelled';this.publish(report);}
  }
}
export const importLiveProgress=new ImportLiveProgress();
