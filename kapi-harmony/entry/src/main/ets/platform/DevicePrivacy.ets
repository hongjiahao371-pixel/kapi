import { common } from '@kit.AbilityKit';
import { systemDateTime, commonEventManager } from '@kit.BasicServicesKit';
import { window } from '@kit.ArkUI';
import { userAuth } from '@kit.UserAuthenticationKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';

export class DevicePrivacy {
  private subscriber?:commonEventManager.CommonEventSubscriber;
  private cancelPrompt?:()=>void;

  uptime():number{
    try{return systemDateTime.getUptime(systemDateTime.TimeType.STARTUP);}catch{return -1;}
  }
  async protect(context:common.UIAbilityContext,active:boolean):Promise<void>{
    const main=await window.getLastWindow(context);
    await main.setWindowPrivacyMode(active);
  }
  monitor(screenLocked:()=>void):void{
    if(this.subscriber)return;
    const sub=commonEventManager.createSubscriberSync({events:[
      commonEventManager.Support.COMMON_EVENT_SCREEN_OFF,commonEventManager.Support.COMMON_EVENT_SCREEN_LOCKED]});
    this.subscriber=sub;
    try{
      commonEventManager.subscribe(sub,(err,event)=>{
        if(this.subscriber!==sub)return;
        if(err)this.stopMonitoring();
        screenLocked();
      });
    }catch{this.stopMonitoring();throw new Error('无法监听设备锁屏');}
  }
  monitored():boolean{return this.subscriber!==undefined;}
  stopMonitoring():void{
    const sub=this.subscriber;this.subscriber=undefined;
    if(sub)try{commonEventManager.unsubscribe(sub);}catch{}
  }
  cancel():void{this.cancelPrompt?.();}
  request(title:string):Promise<boolean>{
    this.cancel();
    const level=userAuth.AuthTrustLevel.ATL2;
    const available:userAuth.UserAuthType[]=[];
    for(const kind of [userAuth.UserAuthType.PIN,userAuth.UserAuthType.FACE,userAuth.UserAuthType.FINGERPRINT]){
      try{userAuth.getAvailableStatus(kind,level);available.push(kind);}catch{}
    }
    if(!available.length)throw new Error('请先在系统设置中配置锁屏密码');
    const params:userAuth.AuthParam={challenge:cryptoFramework.createRandom().generateRandomSync(32).data,
      authType:available,authTrustLevel:level};
    const auth=userAuth.getUserAuthInstance(params,{title:title});
    return new Promise<boolean>((resolve)=>{
      let done=false;
      let timer=-1;
      const finish=(ok:boolean,abort:boolean):void=>{
        if(done)return;
        done=true;
        clearTimeout(timer);
        this.cancelPrompt=undefined;
        try{auth.off('result',callback);}catch{}
        if(abort)try{auth.cancel();}catch{}
        resolve(ok);
      };
      const callback:userAuth.IAuthCallback={
        onResult:(result:userAuth.UserAuthResult):void=>finish(result.result===userAuth.UserAuthResultCode.SUCCESS,false)
      };
      this.cancelPrompt=()=>finish(false,true);
      timer=setTimeout(()=>finish(false,true),60000);
      try{auth.on('result',callback);auth.start();}catch{finish(false,true);}
    });
  }
}
