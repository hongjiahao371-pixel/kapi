/** Fixed diagnostic metadata only; never carry SDK messages, bill fields, IDs or action tokens. */
export type LiveStage='preflight'|'want_agent'|'start_live_view'|'query_live_view'|'accepted'|'update_live_view'|'stop_live_view'|'stopped';
export interface LiveReport {stage:LiveStage;api:number;enabled:number;code:number;resultCode:number;queryCode:number;registered:boolean;outcome:'pending'|'ok'|'failed'|'cancelled';}
const STAGES:LiveStage[]=['preflight','want_agent','start_live_view','query_live_view','accepted','update_live_view','stop_live_view','stopped'];
function code(n:number,fallback:number=0):number{return Number.isSafeInteger(n)&&n>=0&&n<=2147483647?n:fallback;}
export function safeLiveReport(r:LiveReport):LiveReport{return {stage:STAGES.includes(r.stage)?r.stage:'preflight',api:code(r.api),enabled:[-1,0,1].includes(r.enabled)?r.enabled:-1,code:code(r.code),resultCode:code(r.resultCode,-1),queryCode:code(r.queryCode),registered:r.registered===true,outcome:['pending','ok','failed','cancelled'].includes(r.outcome)?r.outcome:'failed'};}
export function liveResultFailure(result:number):string {
  const areas=['','主体卡片','辅助区域','扩展区域','顶部胶囊','外屏'];
  return result>=1&&result<=5?'系统未接受'+areas[result]+'，请在应用内继续核对':'系统返回了未识别的实况窗结果，请在应用内继续核对';
}
export function liveReportText(raw:string,technical:boolean=false,progress:boolean=false):string {
  if(!raw)return '';
  try{
    const r=safeLiveReport(JSON.parse(raw) as LiveReport);let message='';
    if(r.outcome==='cancelled')message='实况窗操作已取消';
    else if(r.code===1003500005)message='当前设备的实况窗场景权益未生效。'+(technical?'请核对华为审批和调测设备的 Push Token，添加满 24 小时后再试。':'请在应用内继续核对。');
    else if(r.code===1003500004||r.enabled===0)message='系统实况窗开关未开启，请在系统应用设置中开启';
    else if(r.code===801||r.api<24)message='当前设备不支持本功能的安全到期处理';
    else if(r.code===401)message='实况窗参数未被系统接受，请在应用内继续核对';
    else if(r.code)message='系统实况窗暂不可用，请在应用内继续核对';
    else if(r.resultCode!==-1&&r.resultCode!==0)message=liveResultFailure(r.resultCode);
    else if(r.outcome==='failed')message='实况窗操作未完成，请在应用内继续核对';
    else if(r.stage==='stopped')message='实况窗已结束';
    else if(r.stage==='query_live_view')message='请求已提交，正在查询系统登记状态';
    else if(r.stage==='accepted')message=r.registered?'系统已登记'+(progress?'识别进度':'核对卡片')+'，是否显示由系统决定':'请求已提交，暂未查到系统活动，请在应用内继续核对';
    else message='正在准备实况窗';
    return technical?message+'\nAPI '+r.api+' · '+r.stage+' · error '+r.code+' · result '+r.resultCode+' · query '+r.queryCode+' · active '+(r.registered?'1':'0'):message;
  }catch{return '暂无有效的实况窗诊断';}
}
/** System surfaces never contain financial details, including amount, merchant or account. */
export function receiptCardPublicCopy(probe:boolean=false):string[]{return probe?['系统卡片检查','仅检查系统能力，不产生账单','能力检查','测试']:['账单截图导入 · 待核对','识别已完成，请继续核对','待核对','1 笔'];}
