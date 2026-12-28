import { common } from '@kit.AbilityKit';
import { asset } from '@kit.AssetStoreKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { util } from '@kit.ArkTS';
import { FamilyProfile, FamilySpace, validateFamilyProfile } from '../core/Family';
import { LedgerStore } from './LedgerStore';
import { NASClient } from './NASClient';

interface AssetFailure {code?:number;}
// Connection credentials never enter ledger backups, CSV or shared sync records.
export class FamilyBooks {
  profile:FamilyProfile|undefined=undefined;
  private namespace:string;
  private client:NASClient;
  constructor(namespace:string,client:NASClient){this.namespace=namespace;this.client=client;}
  private query():asset.AssetMap {
    const q:asset.AssetMap=new Map();q.set(asset.Tag.ALIAS,new util.TextEncoder().encodeInto('guizhang.family.'+this.namespace));return q;
  }
  async load():Promise<void>{
    const q=this.query();q.set(asset.Tag.RETURN_TYPE,asset.ReturnType.ALL);
    try{const rows=await asset.query(q);if(rows.length)this.profile=validateFamilyProfile(JSON.parse(new util.TextDecoder('utf-8').decodeToString(rows[0].get(asset.Tag.SECRET) as Uint8Array)) as FamilyProfile);}
    catch(e){if((e as AssetFailure).code!==24000002)throw new Error('家庭安全配置暂不可读，请解锁后重试；本机账本保留');}
  }
  async save(profile:FamilyProfile):Promise<void>{
    const checked=validateFamilyProfile(profile),q=this.query();q.set(asset.Tag.SECRET,new util.TextEncoder().encodeInto(JSON.stringify(checked)));
    q.set(asset.Tag.ACCESSIBILITY,asset.Accessibility.DEVICE_UNLOCKED);q.set(asset.Tag.SYNC_TYPE,asset.SyncType.NEVER);q.set(asset.Tag.CONFLICT_RESOLUTION,asset.ConflictResolution.OVERWRITE);
    await asset.add(q);this.profile=checked;
  }
  async join(personal:LedgerStore,root:string,code:string):Promise<void>{
    if(this.profile){if(this.profile.pendingPersonal){await this.finishJoin(personal);return;}throw new Error('此安装已有家庭身份，请切换账本，不要重复使用邀请码');}
    if(personal.connection)throw new Error('已有 NAS 个人连接，请使用“连接已有家庭”，不会替换你的个人身份');
    // Persist the consumed invitation result before network work; a failed pull can be resumed.
    await this.save(await this.client.joinFamily(root,code));await this.finishJoin(personal);
  }
  async finishJoin(personal:LedgerStore):Promise<void>{
    const p=this.profile;if(!p||!p.pendingPersonal)return;
    if(personal.connection&&(personal.connection.baseURL!==p.personal.baseURL||personal.connection.deviceID!==p.personal.deviceID))throw new Error('个人连接已变化，已停止绑定以保护本机数据');
    if(!personal.connection){const baseline=personal.ledger.clone(),result=await this.client.bind(baseline,p.personal);await personal.update((l)=>l.acceptSync(result,baseline),p.personal);}
    await this.save({rootURL:p.rootURL,memberID:p.memberID,memberName:p.memberName,personal:p.personal,shared:p.shared,pendingPersonal:false});
  }
  async connect(personal:LedgerStore):Promise<void>{
    if(this.profile){await this.finishJoin(personal);return;}
    if(!personal.connection)throw new Error('请先配对你的个人 NAS，或使用家庭邀请码加入');
    await this.save(await this.client.connectFamily(personal.connection));
  }
  async openShared(context:common.Context,id:string):Promise<LedgerStore>{
    const p=this.profile;if(!p||p.pendingPersonal)throw new Error('请先完成家庭个人空间连接');
    const link=p.shared.find((s:FamilySpace)=>s.spaceID===id);if(!link)throw new Error('未找到家庭空间');
    const md=cryptoFramework.createMd('SHA256');await md.update({data:new util.TextEncoder().encodeInto(this.namespace+'|'+link.baseURL)});
    const digest=await md.digest();const suffix=Array.from(digest.data).map((v:number)=>v.toString(16).padStart(2,'0')).join('').slice(0,32);
    // A brand-new shared store is EMPTY: private history and default local accounts never seed it.
    const store=new LedgerStore('family-'+suffix,false);await store.open(context);
    if(store.connection){if(store.connection.baseURL!==link.baseURL||store.connection.deviceID!==link.deviceID)throw new Error('家庭空间身份已变化，本机缓存保留，请先核对连接');}
    else{const baseline=store.ledger.clone(),result=await this.client.bind(baseline,link);await store.update((l)=>l.acceptSync(result,baseline),link);}
    store.ledger.familyMemberID=p.memberID;return store;
  }
  async clearForTesting():Promise<void>{if(!this.namespace.startsWith('test-'))throw new Error('仅允许清理隔离测试配置');try{await asset.remove(this.query());}catch(e){if((e as AssetFailure).code!==24000002)throw e as Error;}this.profile=undefined;}
}
