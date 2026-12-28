import { FamilyProfile, SpaceConnection, validateFamilyProfile } from './Family';

export interface SnapshotInfo {name:string;size:number;created_at:number;}
interface SnapshotPage {items:SnapshotInfo[]|null;}
export function snapshotList(raw:string):SnapshotInfo[]{
  if(typeof raw!=='string'||raw.length>1048576)throw new Error('快照列表过大，请前往 NAS 面板查看');
  let page:SnapshotPage;
  try{page=JSON.parse(raw) as SnapshotPage;}catch{throw new Error('无法读取快照列表，请确认 NAS 版本');}
  if(page&&page.items===null)return [];
  if(!page||!Array.isArray(page.items)||page.items.length>1000)throw new Error('快照列表无效');
  const seen=new Set<string>();
  for(const item of page.items){
    if(!item||typeof item.name!=='string'||!/^kapi-[A-Za-z0-9._-]{1,120}\.zip$/.test(item.name)||seen.has(item.name)||
      !Number.isSafeInteger(item.size)||item.size<0||!Number.isSafeInteger(item.created_at)||item.created_at<1||item.created_at>8640000000000000)
      throw new Error('快照信息无效，请前往 NAS 面板查看');
    seen.add(item.name);
  }
  return page.items.sort((a:SnapshotInfo,b:SnapshotInfo)=>b.created_at-a.created_at);
}

export interface FamilyTarget {id:string;label:string;link:SpaceConnection;member:string;}
export interface FamilyReport {succeeded:number;failed:number;messages:string[];}
export function checkTarget(target:FamilyTarget,connection:SpaceConnection|undefined,origin:string,member:string):void{
  if(!connection||target.link.baseURL!==connection.baseURL||target.link.token!==connection.token||
    target.link.deviceID!==connection.deviceID||origin!==connection.deviceID||target.member!==member)
    throw new Error('连接身份与当前账本不一致，请先核对 NAS');
}
export function familyTargets(profile:FamilyProfile,personal:SpaceConnection|undefined):FamilyTarget[]{
  if(!personal||profile.pendingPersonal)throw new Error('请先完成个人账本连接');
  const p=validateFamilyProfile(profile);
  const list:FamilyTarget[]=[{id:'',label:'个人空间',link:p.personal,member:''}];
  checkTarget(list[0],personal,personal.deviceID,'');
  for(const s of p.shared){
    const stored=profile.shared.find(v=>v.spaceID===s.spaceID);
    if(!stored||stored.baseURL!==s.baseURL||!s.name.trim()||s.name.length>120)throw new Error('家庭空间与已保存地址不一致');
    if(list.some((v:FamilyTarget)=>v.link.token===s.token))throw new Error('不同空间的授权重复，请核对家庭连接');
    list.push({id:s.spaceID,label:s.name,link:s,member:p.memberID});
  }
  return list;
}

// Finish each independent scope before starting the next. Failures never switch the active ledger.
export async function runFamilyTargets(targets:FamilyTarget[],perform:(target:FamilyTarget)=>Promise<string>):Promise<FamilyReport>{
  const report:FamilyReport={succeeded:0,failed:0,messages:[]};
  for(const target of targets){
    try{
      const result=await perform(target);
      report.succeeded++;report.messages.push(target.label+' · '+result);
    }catch{
      report.failed++;report.messages.push(target.label+' · 未完成，请在该空间检查连接后重试');
    }
  }
  return report;
}
