import { decodeNASRecord, encodeNASChange } from '../core/NASWire';
import { http } from '@kit.NetworkKit';
import { Ledger, LedgerRecord, Change } from '../core/Ledger';
import { normalizeNASURL, familyProfile, FamilyProfile, FamilyWireSession, SpaceConnection, nasRoot } from '../core/Family';
import { SnapshotInfo, snapshotList } from '../core/FamilyMaintenance';
import { NASTrust } from './NASTrust';
export type Connection = SpaceConnection;
interface FailureCode {code:number;}
interface PairResponse {device_id:string;token:string;}
interface PairRequest {pair_code:string;device_name:string;}
interface ChangeItem {snapshot:LedgerRecord;}
interface ChangePage {changes:ChangeItem[];cursor:number;has_more:boolean;}
interface PushRequest {device_id:string;changes:Change[];}
interface Rejection {change_id:string;reason:string;kind?:string;}
interface PushResponse {applied:string[];rejected:Rejection[];cursor:number;}
export interface SyncCounts {pushed:number;pulled:number;retried:boolean;}
interface Download {rows:LedgerRecord[];cursor:number;}

export function normalizeURL(text:string):string {
  return normalizeNASURL(text);
}
export class NASClient {
  trust:NASTrust=new NASTrust();
  async joinFamily(root:string,code:string):Promise<FamilyProfile>{
    const url=normalizeNASURL(root,true);
    if(!/^[a-f0-9]{24}$/.test(code.trim()))throw new Error('请填写 NAS 生成的完整家庭邀请码');
    const response=await this.request(url,'/v1/family/join','',JSON.stringify({code:code.trim(),device_name:'归账 HarmonyOS',protocol:'family-spaces-v1'}));
    return familyProfile(url,JSON.parse(response) as FamilyWireSession);
  }
  async connectFamily(personal:SpaceConnection):Promise<FamilyProfile>{
    const root=nasRoot(personal.baseURL);
    const response=await this.request(root,'/v1/family/connections',personal.token,JSON.stringify({device_name:'归账 HarmonyOS',protocol:'family-spaces-v1'}));
    return familyProfile(root,JSON.parse(response) as FamilyWireSession,personal);
  }
  private async request(baseURL:string,path:string,token:string,body:string='',counts?:SyncCounts):Promise<string> {
    const client=http.createHttp();
    try {
      const headers:Record<string,string>={'Content-Type':'application/json'};
      if(token)headers['Authorization']='Bearer '+token;
      const options:http.HttpRequestOptions={
        method:body?http.RequestMethod.POST:http.RequestMethod.GET,
        header:headers,extraData:body,readTimeout:20000,connectTimeout:10000,
        expectDataType:http.HttpDataType.STRING
      };
      options.usingCache=false;
      if(path==='/v1/backups'){options.maxLimit=1048576;}
      if(baseURL.startsWith('https://')){const ca=await this.trust.path(baseURL);if(ca)options.caPath=ca;}
      // OS hostname and chain verification stay enabled, including with a private NAS CA.
      const endpoint=normalizeURL(baseURL)+path;
      let response:http.HttpResponse;
      try{response=await client.request(endpoint,options);}
      catch(e){
        const code=(e as FailureCode).code;
        if(!counts||counts.retried||![2300006,2300007,2300028,2300052,2300056].includes(code))throw e as Error;
        counts.retried=true;
        await new Promise<void>((done)=>setTimeout(done,450));
        const fallback=http.createHttp();
        try{response=await fallback.request(endpoint,options);}finally{fallback.destroy();}
      }
      // Retry only incremental reads or the exact same idempotent push. Never replay pair/join.
      if(counts&&!counts.retried&&[502,503,504].includes(response.responseCode)){
        counts.retried=true;
        await new Promise<void>((done)=>setTimeout(done,450));
        const retry=http.createHttp();
        try{response=await retry.request(endpoint,options);}finally{retry.destroy();}
      }
      if(response.responseCode<200||response.responseCode>=300)throw new Error(response.responseCode===401?'NAS 登录已失效，请重新配对':response.responseCode===403?'NAS 拒绝访问，请检查家庭成员身份或账单归属；本机数据保留':'NAS 请求失败（'+response.responseCode+'），账本保留在本机');
      return response.result as string;
    } finally {client.destroy();}
  }
  async snapshots(connection:Connection):Promise<SnapshotInfo[]>{
    if(!connection.token||!connection.deviceID)throw new Error('请先连接 NAS');
    // The plural endpoint only lists metadata. The singular one creates and rotates archives.
    return snapshotList(await this.request(connection.baseURL,'/v1/backups',connection.token));
  }
  async pair(url:string,code:string):Promise<Connection> {
    if(!/^\d{4,12}$/.test(code.trim()))throw new Error('请填写面板生成的配对码');
    const body:PairRequest={pair_code:code.trim(),device_name:'归账 HarmonyOS'};
    const result=JSON.parse(await this.request(url,'/v1/pair','',JSON.stringify(body))) as PairResponse;
    if(!result.device_id||!result.token)throw new Error('NAS 配对响应无效');
    return {baseURL:normalizeURL(url),token:result.token,deviceID:result.device_id};
  }
  private async pull(connection:Connection,since:number,counts?:SyncCounts):Promise<Download> {
    let cursor=since;const rows:LedgerRecord[]=[];
    for(let page=0;page<1000;page++){
      const result=JSON.parse(await this.request(connection.baseURL,'/v1/changes?since='+cursor+'&limit=200',connection.token,'',counts)) as ChangePage;
      if(!result||typeof result.has_more!=='boolean'||!Array.isArray(result.changes)||!Number.isSafeInteger(result.cursor)||result.cursor<cursor)throw new Error('NAS 返回了无效同步数据');
      result.changes.forEach((item:ChangeItem)=>rows.push(decodeNASRecord(item.snapshot)));
      if((result.has_more||result.changes.length>0)&&result.cursor===cursor)throw new Error('NAS 同步游标没有推进');
      cursor=result.cursor;
      if(!result.has_more)return {rows:rows,cursor:cursor};
    }
    throw new Error('同步数据过多，请稍后重试');
  }
  async bind(ledger:Ledger,connection:Connection):Promise<Ledger> {
    const downloaded=await this.pull(connection,0);
    const candidate=ledger.clone();candidate.bind(connection.deviceID,downloaded.rows);
    candidate.state.cursor=downloaded.cursor;return candidate;
  }
  async synchronize(ledger:Ledger,connection:Connection,counts:SyncCounts={pushed:0,pulled:0,retried:false}):Promise<Ledger> {
    if(ledger.state.origin!==connection.deviceID)throw new Error('账本与配对设备身份不一致，请重新配对');
    const candidate=ledger.clone();
    const ids=candidate.state.pending.map((c:Change)=>c.change_id);
    if(new Set(ids).size!==ids.length||candidate.state.pending.some((c:Change)=>c.origin!==connection.deviceID))throw new Error('待同步改动的来源或标识异常，本机数据已保留');
    const before=await this.pull(connection,candidate.state.cursor,counts);counts.pulled=before.rows.length;candidate.ingest(before.rows,before.cursor);
    candidate.assertNoRemoteDuplicates();
    // Existing local change IDs stay queued until the server explicitly acknowledges them.
    for(let batch=0;candidate.state.pending.length&&batch<1000;batch++){
      const sent=candidate.state.pending.slice(0,100);
      const body:PushRequest={device_id:connection.deviceID,changes:sent.map((c:Change)=>encodeNASChange(c))};
      const result=JSON.parse(await this.request(connection.baseURL,'/v1/push',connection.token,JSON.stringify(body),counts)) as PushResponse;
      if(!result||!Array.isArray(result.applied)||!Array.isArray(result.rejected))throw new Error('NAS 没有确认同步结果');
      if(result.rejected.length)throw new Error('部分同步被拒绝：'+result.rejected[0].reason+'。本机数据和待同步队列已保留');
      const ack=new Set(result.applied);
      if(result.applied.length!==sent.length||ack.size!==sent.length||sent.some((c:Change)=>!ack.has(c.change_id)))
        throw new Error('NAS 回执与本批改动不符，本机队列已保留，请稍后重新同步');
      candidate.state.pending.splice(0,sent.length);counts.pushed+=sent.length;
    }
    if(candidate.state.pending.length)throw new Error('待同步队列较大，请稍后重试');
    const after=await this.pull(connection,candidate.state.cursor,counts);counts.pulled+=after.rows.length;candidate.ingest(after.rows,after.cursor);
    return candidate;
  }
}
