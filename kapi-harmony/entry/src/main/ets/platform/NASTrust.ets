import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { fileIo } from '@kit.CoreFileKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { util } from '@kit.ArkTS';
import { nasRoot } from '../core/Family';

export class NASTrust {
  private context?:common.Context;
  private prefs?:preferences.Preferences;
  async open(context:common.Context):Promise<void>{this.context=context;this.prefs=await preferences.getPreferences(context,{name:'nas-tls-trust'});}
  async certificate(root:string):Promise<string>{return this.prefs?await this.prefs.get(nasRoot(root),'') as string:'';}
  async save(root:string,pem:string):Promise<string>{
    const url=nasRoot(root);if(!url.startsWith('https://'))throw new Error('请先填写 HTTPS NAS 地址');
    const clean=pem.trim();
    if(clean.length>8000||!/^-----BEGIN CERTIFICATE-----\s+[A-Za-z0-9+/=\s]+\s+-----END CERTIFICATE-----$/.test(clean)||clean.split('BEGIN CERTIFICATE').length!==2||/PRIVATE KEY/.test(clean))throw new Error('请选择单张 PEM 格式的公开 CA 证书，不要导入私钥');
    if(!this.prefs)throw new Error('NAS 安全设置尚未加载');
    await this.prefs.put(url,clean+'\n');await this.prefs.flush();return await this.digest(clean.replace(/\s+/g,''));
  }
  private async digest(text:string):Promise<string>{const md=cryptoFramework.createMd('SHA256');await md.update({data:new util.TextEncoder().encodeInto(text)});return Array.from((await md.digest()).data).map((v:number)=>v.toString(16).padStart(2,'0')).join('');}
  async path(root:string):Promise<string>{
    const pem=await this.certificate(root);if(!pem||!this.context)return '';
    const dir=this.context.filesDir+'/nas-trust';if(!await fileIo.access(dir))await fileIo.mkdir(dir,true);
    const path=dir+'/'+await this.digest(nasRoot(root)+pem)+'.pem';
    if(!await fileIo.access(path)){const f=await fileIo.open(path,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);try{await fileIo.write(f.fd,pem);await fileIo.fsync(f.fd);}finally{await fileIo.close(f);}}
    return path;
  }
}
