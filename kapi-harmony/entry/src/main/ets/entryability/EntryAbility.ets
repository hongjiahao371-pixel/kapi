import { importLiveProgress } from '../platform/ImportLiveProgress';
import { shortcutRoute } from '../core/ShortcutSession';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { UIAbility, Want } from '@kit.AbilityKit';
import { window } from '@kit.ArkUI';
import { systemShare } from '@kit.ShareKit';
import { sharedImageURI } from '../core/QuickCapture';
import { quickCapture } from '../platform/QuickCapture';
import { receiptLiveView } from '../platform/ReceiptLiveView';
export default class EntryAbility extends UIAbility {
  onForeground():void{AppStorage.setOrCreate('captureAppForeground',true);}
  onBackground():void{AppStorage.setOrCreate('captureAppForeground',false);}
  private ledgerStorageName:string='ledger-v1';
  onCreate(want:Want):void {
    AppStorage.setOrCreate('captureAppForeground',false);
    if(this.context.applicationInfo.debug)console.info('IMPORT_STAGE create');
    // UI acceptance uses an isolated ledger only in a debuggable local build.
    const requested=want.parameters?.['guizhangTestLedger'];
    if(this.context.applicationInfo.debug&&typeof requested==='string'&&/^test-[A-Za-z0-9_-]{1,72}$/.test(requested))this.ledgerStorageName=requested;
    AppStorage.setOrCreate('ledgerStorageName',this.ledgerStorageName);
    const testImport=want.parameters?.['guizhangTestImportText'];AppStorage.setOrCreate('guizhangTestImportText',this.context.applicationInfo.debug&&this.ledgerStorageName.startsWith('test-')&&typeof testImport==='string'&&testImport.length<16384?testImport:'');
    AppStorage.setOrCreate('incomingImageURI','');AppStorage.setOrCreate('incomingCapturedReceipt','');AppStorage.setOrCreate('receiptCardCommand','');AppStorage.setOrCreate('reminderOpen','');
    this.receive(want);
  }
  onNewWant(want:Want):void {this.receive(want);}
  private receive(want:Want):void {
    const origin=want.parameters?.['ohos.aafwk.param.callerBundleName'];
    const raw=want.parameters?.['gzAction'];
    const selected=shortcutRoute(typeof raw==='string'?raw:'');
    const scene=origin==='com.huawei.hmos.ailife'||origin==='com.huawei.hmos.ecaengine';
    if(this.context.applicationInfo.debug&&this.ledgerStorageName.startsWith('test-'))
      hilog.info(0,'GzQuick','origin=%{public}s route=%{public}s',typeof origin==='string'&&/^com\.huawei\.[a-zA-Z0-9_.]+$/.test(origin)?origin:'other',selected);
    if(selected||scene)AppStorage.setOrCreate('shortcutCommand',selected||'entry');
    if(typeof want.uri==='string'&&(want.uri.startsWith('guizhang://scheduled-reminder/')||want.uri==='guizhang://reminder-probe'))AppStorage.setOrCreate('reminderOpen',want.uri);
    const action=want.parameters?.['receiptCardAction'];const token=want.parameters?.['receiptCardToken'];
    if((action==='review'||action==='confirm'||action==='probe')&&typeof token==='string'&&/^[0-9a-f-]{36}$/i.test(token))AppStorage.setOrCreate('receiptCardCommand',JSON.stringify([action,token]));
    if(want.action==='ohos.want.action.sendData')this.receiveShare(want);
  }
  private async receiveShare(want:Want):Promise<void>{
    try{const data=await systemShare.getSharedData(want);const uri=sharedImageURI(data.getRecords());AppStorage.setOrCreate('shareIncomingError','');AppStorage.setOrCreate('incomingImageURI',uri);}
    catch{AppStorage.setOrCreate('shareIncomingError','图片分享未能读取，请一次分享一张本机截图，或从相册选择');}
  }
  onDestroy():void {importLiveProgress.stop().catch(()=>{});quickCapture.stop().catch(()=>{});receiptLiveView.stop().catch(()=>{});}
  onWindowStageCreate(stage:window.WindowStage):void {if(this.context.applicationInfo.debug)console.info('IMPORT_STAGE window');try{
      const main=stage.getMainWindowSync();
      const update=(status:window.WindowStatusType):void=>{
        AppStorage.setOrCreate('quickSmallWindow',status===window.WindowStatusType.FLOATING);
      };
      update(main.getWindowStatus());main.on('windowStatusChange',update);
    }catch{}
    const storage=new LocalStorage();storage.setOrCreate('ledgerStorageName',this.ledgerStorageName);stage.loadContent('pages/Index',storage,(err)=>{if(this.context.applicationInfo.debug)console.info('IMPORT_STAGE content '+err.code);});}
}
