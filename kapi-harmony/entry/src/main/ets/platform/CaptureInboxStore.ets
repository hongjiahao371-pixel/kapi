import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { fileIo } from '@kit.CoreFileKit';
import { util } from '@kit.ArkTS';
import { Receipt } from '../core/Receipt';
import { CaptureInboxState, CaptureItem, emptyCaptureInbox, decodeCaptureInbox, enqueueCapture, removeCapture, removeSelectedCaptures, nextCapture, selectedCapture } from '../core/CaptureInbox';

/** Private, per-space pending receipts. Recognition never writes a ledger or the gallery. */
export class CaptureInboxStore {
  private state:CaptureInboxState=emptyCaptureInbox();
  private prefs:preferences.Preferences|undefined;
  private directory:string='';
  private head:string='';
  private busy:boolean=false;
  async open(context:common.Context,namespace:string):Promise<void>{
    if(!/^[A-Za-z0-9_-]{1,80}$/.test(namespace))throw new Error('截屏空间无效');
    this.directory=context.filesDir+'/'+namespace+'-capture-inbox';
    if(!(await fileIo.access(this.directory)))await fileIo.mkdir(this.directory,true);
    this.prefs=await preferences.getPreferences(context,{name:namespace+'-capture-inbox'});
    this.head=await this.prefs.get('head','') as string;
    if(this.head){if(!/^pending-[0-9a-f-]+\.json$/.test(this.head))throw new Error('待核对索引损坏，原文件已保留');this.state=decodeCaptureInbox(await fileIo.readText(this.directory+'/'+this.head));}
    else if((await fileIo.listFile(this.directory)).some((name:string)=>/^pending-.*\.json$/.test(name)))throw new Error('发现未恢复的待核对记录，原文件已保留');
  }
  first(excluding:string=''):CaptureItem|undefined{return nextCapture(this.state,excluding);}
  snapshot():CaptureItem[]{return JSON.parse(JSON.stringify(this.state.items.slice(0,5))) as CaptureItem[];}
  selected(expected:CaptureItem):CaptureItem{return selectedCapture(this.state,expected);}
  count():number{return this.state.items.length;}
  async add(receipt:Receipt,ledgerID:string=''):Promise<void>{await this.write(enqueueCapture(this.state,receipt,util.generateRandomUUID(true),Date.now(),ledgerID));}
  async remove(id:string):Promise<void>{await this.write(removeCapture(this.state,id));}
  async removeSelected(items:CaptureItem[]):Promise<void>{await this.write(removeSelectedCaptures(this.state,items));}
  private async write(next:CaptureInboxState):Promise<void>{
    if(next===this.state)return;
    if(this.busy||!this.prefs)throw new Error('待核对记录正在保存，请稍后');
    this.busy=true;const old=this.head;const name='pending-'+util.generateRandomUUID(true)+'.json';
    try{
      const text=JSON.stringify(next);const file=await fileIo.open(this.directory+'/'+name,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY);
      try{if(await fileIo.write(file.fd,text)!==new util.TextEncoder().encodeInto(text).length)throw new Error('待核对记录写入不完整');await fileIo.fsync(file.fd);}finally{await fileIo.close(file);}
      await this.prefs.put('head',name);
      try{await this.prefs.flush();}catch(e){await this.prefs.put('head',old);throw e as Error;}
      this.head=name;this.state=next;
      if(old)try{await fileIo.unlink(this.directory+'/'+old);}catch{}
    }finally{this.busy=false;}
  }
}
