import { Ledger, LedgerRecord, str } from './Ledger';

export interface SpaceConnection { baseURL:string; token:string; deviceID:string; }
export interface FamilySpace extends SpaceConnection { spaceID:string; name:string; }
export interface FamilyProfile {
  rootURL:string; memberID:string; memberName:string; personal:SpaceConnection;
  shared:FamilySpace[]; pendingPersonal:boolean;
}
export interface FamilyWireSpace { space_id:string; kind:string; name:string; base_path:string; device_id:string; token:string; }
export interface FamilyWireMember { id:string; name:string; active:boolean; }
export interface FamilyWireSession { member:FamilyWireMember; personal?:FamilyWireSpace; shared:FamilyWireSpace[]; }
export function normalizeNASURL(text:string,rootOnly:boolean=false):string {
  const s=text.trim().replace(/\/$/,'');
  const match=/^(https?:\/\/(?:\[[0-9a-fA-F:]+\]|[a-zA-Z0-9.-]+)(?::[0-9]{1,5})?)(\/family\/space\/(?:private|shared)\/[a-f0-9]{24})?$/.exec(s);
  if(!match||(rootOnly&&match[2]))throw new Error(rootOnly?'请输入 NAS 首页地址，不要填写家庭空间路径':'请输入有效 NAS 地址或归账家庭空间地址');
  const authority=match[1].replace(/^https?:\/\//,'');
  const port=authority.startsWith('[')?authority.slice(authority.indexOf(']')+1):authority.includes(':')?authority.slice(authority.lastIndexOf(':')):'';
  if(port&&(Number(port.slice(1))<1||Number(port.slice(1))>65535))throw new Error('NAS 端口无效');
  return s;
}
export function nasRoot(text:string):string {return normalizeNASURL(text).split('/family/space/')[0];}
function space(root:string,value:FamilyWireSpace,kind:string):FamilySpace {
  if(!value||!/^[a-f0-9]{24}$/.test(value.space_id)||value.kind!==kind||typeof value.name!=='string'||!value.device_id||!value.token)throw new Error('NAS 返回的家庭连接无效');
  const expected='/family/space/'+(kind==='SHARED'?'shared/':'private/')+value.space_id;
  if(value.base_path!==expected)throw new Error('NAS 返回的家庭空间路径不匹配');
  return {spaceID:value.space_id,name:value.name,baseURL:root+expected,deviceID:value.device_id,token:value.token};
}
export function familyProfile(rootText:string,wire:FamilyWireSession,personal?:SpaceConnection):FamilyProfile {
  const root=normalizeNASURL(rootText,true),member=wire.member;
  if(!member||!member.active||!(member.id==='owner'||/^[a-f0-9]{24}$/.test(member.id))||typeof member.name!=='string'||!Array.isArray(wire.shared)||!wire.shared.length)throw new Error('家庭身份无效或没有共享账本');
  const own=wire.personal?space(root,wire.personal,'PERSONAL'):personal;
  if(!own||nasRoot(own.baseURL)!==root||!own.token||!own.deviceID)throw new Error('家庭个人连接无效');
  if(member.id!=='owner'&&own.baseURL!==root+'/family/space/private/'+member.id)throw new Error('个人空间与家庭成员不一致');
  if(member.id==='owner'&&own.baseURL!==root)throw new Error('原个人账本地址不匹配');
  const shared=wire.shared.map((v:FamilyWireSpace)=>space(root,v,'SHARED'));
  if(new Set(shared.map((v:FamilySpace)=>v.spaceID)).size!==shared.length)throw new Error('家庭空间重复');
  return {rootURL:root,memberID:member.id,memberName:member.name,personal:own,shared:shared,pendingPersonal:!!wire.personal};
}
export function validateFamilyProfile(value:FamilyProfile):FamilyProfile {
  const root=normalizeNASURL(value.rootURL,true);
  const wire:FamilyWireSession={member:{id:value.memberID,name:value.memberName,active:true},shared:value.shared.map((s:FamilySpace):FamilyWireSpace=>({space_id:s.spaceID,kind:'SHARED',name:s.name,base_path:s.baseURL.slice(root.length),device_id:s.deviceID,token:s.token}))};
  const result=familyProfile(root,wire,value.personal);result.pendingPersonal=value.pendingPersonal;return result;
}
export function familyAuthor(row:LedgerRecord):string {
  let value=str(row,'family_created_by');
  for(let i=0;i<3&&value.startsWith('"');i++){try{const decoded=JSON.parse(value) as string;if(typeof decoded!=='string')return '';value=decoded;}catch{return '';}}
  return value;
}
export function familyEditable(ledger:Ledger,row:LedgerRecord,member:string):boolean {
  if(!member)return true;
  const author=familyAuthor(row);if(author)return author===member;
  // Unacknowledged local creations may be edited offline. Unattributed remote bills fail closed.
  return ledger.state.pending.some((c)=>c.entity==='txn'&&c.entity_id===row.entity_id&&c.op==='upsert'&&c.origin===ledger.state.origin)&&
    Object.values(row.fv).every((s)=>s.d===ledger.state.origin);
}
