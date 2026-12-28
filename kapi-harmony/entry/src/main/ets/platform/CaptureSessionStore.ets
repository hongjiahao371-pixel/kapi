import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { CaptureSession, readCaptureSession, recoveredCaptureSession } from '../core/CaptureSession';

export class CaptureSessionStore {
  private prefs:preferences.Preferences|undefined;
  private writing:Promise<void>=Promise.resolve();
  async open(context:common.Context,namespace:string):Promise<CaptureSession|undefined>{
    if(!/^[A-Za-z0-9_-]{1,80}$/.test(namespace))throw new Error('截屏空间无效');
    this.prefs=await preferences.getPreferences(context,{name:namespace+'-capture-task'});
    const previous=readCaptureSession(await this.prefs.get('state','') as string);
    if(!previous)return undefined;
    const recovered=recoveredCaptureSession(previous);await this.save(recovered);return recovered;
  }
  save(state:CaptureSession):Promise<void>{
    if(!this.prefs)return Promise.reject(new Error('截屏任务存储尚未就绪'));
    const prefs=this.prefs,text=JSON.stringify(state);
    const next=this.writing.catch(()=>{}).then(async()=>{await prefs.put('state',text);await prefs.flush();});
    this.writing=next;return next;
  }
}
