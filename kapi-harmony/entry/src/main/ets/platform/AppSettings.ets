import { common } from '@kit.AbilityKit';
import { asset } from '@kit.AssetStoreKit';
import { util } from '@kit.ArkTS';
import { CloudConfig, emptyCloudConfig, cloudWire } from '../core/CloudVision';

interface AssetError {code?:number;}
const CLOUD_ALIAS='guizhang.cloud.configuration.v1';
// The complete configuration lives in the OS vault, outside LedgerState, NAS sync and exports.
export class AppSettings {
  private ready:boolean=false;
  private alias:string=CLOUD_ALIAS;
  constructor(testNamespace:string='') {
    if(testNamespace){if(!/^test-[A-Za-z0-9_-]{1,72}$/.test(testNamespace))throw new Error('测试配置命名空间无效');this.alias='guizhang.cloud.testing.'+testNamespace;}
  }
  async open(_context:common.Context):Promise<void> {this.ready=true;}
  private query():asset.AssetMap {
    const q:asset.AssetMap=new Map();q.set(asset.Tag.ALIAS,new util.TextEncoder().encodeInto(this.alias));return q;
  }
  async loadCloud():Promise<CloudConfig> {
    if(!this.ready)throw new Error('设置尚未加载');
    const query=this.query();query.set(asset.Tag.RETURN_TYPE,asset.ReturnType.ALL);
    try{
      const rows=await asset.query(query);if(!rows.length)return emptyCloudConfig();
      const secret=rows[0].get(asset.Tag.SECRET) as Uint8Array;
      const c=JSON.parse(new util.TextDecoder('utf-8').decodeToString(secret)) as CloudConfig;
      if(typeof c.baseURL!=='string'||typeof c.model!=='string'||typeof c.apiKey!=='string'||typeof c.cloudOnlyScreenshots!=='boolean')throw new Error('invalid');
      return c;
    }catch(e){if((e as AssetError).code===24000002)return emptyCloudConfig();throw new Error('无法读取安全配置，请解锁设备后重试');}
  }
  async saveCloud(config:CloudConfig):Promise<void> {
    if(!this.ready)throw new Error('设置尚未加载');
    cloudWire(config,'配置校验');
    const c:CloudConfig={baseURL:config.baseURL.trim(),model:config.model.trim(),apiKey:config.apiKey.trim(),cloudOnlyScreenshots:config.cloudOnlyScreenshots};
    const attributes=this.query();attributes.set(asset.Tag.SECRET,new util.TextEncoder().encodeInto(JSON.stringify(c)));
    attributes.set(asset.Tag.ACCESSIBILITY,asset.Accessibility.DEVICE_UNLOCKED);
    attributes.set(asset.Tag.SYNC_TYPE,asset.SyncType.NEVER);
    // Do not set IS_PERSISTENT: default assets are deleted on uninstall, and the tag requires a privileged permission.
    attributes.set(asset.Tag.CONFLICT_RESOLUTION,asset.ConflictResolution.OVERWRITE);
    try{await asset.add(attributes);}catch{throw new Error('系统安全存储未能保存配置，请解锁设备后重试');}
  }
  async clearCloud():Promise<void> {
    if(!this.ready)throw new Error('设置尚未加载');
    try{await asset.remove(this.query());}catch(e){if((e as AssetError).code!==24000002)throw new Error('安全配置未能清除，请重试');}
  }
}
