import { FamilyProfile, normalizeNASURL, SpaceConnection } from './Family';
import { checkTarget, familyTargets, FamilyTarget } from './FamilyMaintenance';

export interface PanelBook {
  link?:SpaceConnection;
  origin:string;
  member:string;
}

export interface PanelSession {
  personal:PanelBook;
  current:PanelBook;
  activeID:string;
  profile?:FamilyProfile;
  pairedAddress:string;
  shownAddress:string;
}

// Only a saved and verified root or a listed family space is a valid browser
// destination. Do not bind a shared store to construct a URL: binding can sync.
export function panelURL(session:PanelSession,spaceID:string):string {
  const personal=session.personal.link,current=session.current.link;
  if(!personal||!current||!personal.token.trim()||!personal.deviceID.trim()||
     current.baseURL!==session.pairedAddress||current.baseURL!==session.shownAddress.trim())
    throw new Error('请先核对当前配对地址和设备身份');
  let link=personal;
  if(session.profile){
    const targets=familyTargets(session.profile,personal);
    checkTarget(targets[0],personal,session.personal.origin,session.personal.member);
    const active=targets.find((v:FamilyTarget)=>v.id===session.activeID);
    const requested=targets.find((v:FamilyTarget)=>v.id===spaceID);
    if(!active||!requested)throw new Error('家庭空间已变化，请核对连接');
    checkTarget(active,current,session.current.origin,session.current.member);
    link=requested.link;
  }else{
    const root:FamilyTarget={id:'',label:'个人空间',link:personal,member:''};
    if(session.activeID||spaceID)throw new Error('请先连接家庭空间');
    checkTarget(root,personal,session.personal.origin,session.personal.member);
    checkTarget(root,current,session.current.origin,session.current.member);
  }
  const base=normalizeNASURL(link.baseURL,!session.profile);
  if(!link.token.trim()||!link.deviceID.trim()||base!==link.baseURL)throw new Error('请核对已配对的 NAS 地址');
  if(!base.startsWith('https://'))throw new Error('为保护面板登录信息，请使用 HTTPS 配对地址');
  return base+'/panel/';
}

// The OS gets only the panel path. Authentication remains in the browser;
// an OS error can include the URL, so never echo its message to diagnostics.
export async function openPanel(session:PanelSession,spaceID:string,launch:(url:string)=>Promise<void>):Promise<void>{
  const url=panelURL(session,spaceID);
  try{await launch(url);}catch{throw new Error('无法打开 NAS 面板，请检查系统浏览器');}
}
