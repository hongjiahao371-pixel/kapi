import { diagnosticSummary, probeActive } from '../core/DiagnosticSummary';
import { common } from '@kit.AbilityKit';
import { fileIo, picker } from '@kit.CoreFileKit';
import { util } from '@kit.ArkTS';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { LiveReport, safeLiveReport } from '../core/LiveViewReport';

export type DiagnosticEvent='app_open'|'local_ocr'|'cloud_bill'|'cloud_holdings'|'cloud_text'|'import_parse'|'import_save'|'nas_sync'|'file_export'|'settings_save'|'screen_capture'|'capture_schedule'|'capture_pending'|'live_view'|'shared_image'|'capture_ball'|'import_progress'|'stage_capture'|'stage_encode'|'stage_ocr'|'stage_review';
export type DiagnosticOutcome='ok'|'failed'|'cancelled';
interface DiagnosticEntry {at:string;event:DiagnosticEvent;outcome:DiagnosticOutcome;durationMs:number;count:number;code:number;live?:LiveReport;}
interface DiagnosticReport {schema:number;privacy:string;events:DiagnosticEntry[];}
const EVENTS:DiagnosticEvent[]=['app_open','local_ocr','cloud_bill','cloud_holdings','cloud_text','import_parse','import_save','nas_sync','file_export','settings_save','screen_capture','capture_schedule','capture_pending','live_view','shared_image','capture_ball','import_progress','stage_capture','stage_encode','stage_ocr','stage_review'];
const OUTCOMES:DiagnosticOutcome[]=['ok','failed','cancelled'];
function bounded(value:number,max:number):number {return Number.isFinite(value)?Math.max(0,Math.min(max,Math.round(value))):0;}
// Fixed metadata only. No free-form messages, URLs, model names, bill fields, images or credentials.
export class Diagnostics {
  private entries:DiagnosticEntry[]=[];
  private path:string='';
  private saving:Promise<void>=Promise.resolve();
  private name:string='diagnostics-v1';
  constructor(testNamespace:string='') {
    if(testNamespace){if(!/^test-[A-Za-z0-9_-]{1,72}$/.test(testNamespace))throw new Error('测试诊断命名空间无效');this.name='diagnostics-'+testNamespace;}
  }
  private startTime:number=0;
  monitoring():boolean{return probeActive(this.startTime,Date.now());}
  setProbe(enabled:boolean):void{this.startTime=enabled?Date.now():0;}
  stage(event:DiagnosticEvent,start:number):void{
    if(this.monitoring())this.record(event,'ok',Date.now()-start);
  }
  summary():string{return diagnosticSummary(this.entries,Date.now());}
  async open(context:common.Context,space:string=''):Promise<void> {
    if(space){
      const name=/^test-[A-Za-z0-9_-]{1,72}$/.test(space)?'diagnostics-'+space:'diagnostics-v1';
      if(this.name!==name){this.entries=[];this.path='';this.startTime=0;this.name=name;}
    }
    if(this.path===context.filesDir+'/'+this.name+'.json')return;
    const path=context.filesDir+'/'+this.name+'.json';
    try{
      if(await fileIo.access(path)){
        const stat=await fileIo.stat(path);if(stat.size>100000)throw new Error('oversized');
        const previous=JSON.parse(await fileIo.readText(path)) as DiagnosticReport;
        if(previous.schema===1&&Array.isArray(previous.events)){
          const safe:DiagnosticEntry[]=[];
          for(const row of previous.events.slice(-120)){
            if(!row||!EVENTS.includes(row.event)||!OUTCOMES.includes(row.outcome)||typeof row.at!=='string'||!/^20\d{2}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/.test(row.at))continue;
            const entry:DiagnosticEntry={at:row.at,event:row.event,outcome:row.outcome,durationMs:bounded(row.durationMs,3600000),count:bounded(row.count,1000000),code:bounded(row.code,2147483647)};
            if((row.event==='live_view'||row.event==='import_progress')&&row.live)entry.live=safeLiveReport(row.live);safe.push(entry);
          }
          this.entries=safe.concat(this.entries).slice(-120);
        }
      }
    }catch{} // Diagnostics must never prevent opening or saving the ledger.
    this.path=path;this.persist();
  }
  private persist():void {
    if(!this.path)return;const path=this.path;const text=this.snapshot();
    this.saving=this.saving.then(async()=>{
      const file=await fileIo.open(path+'.tmp',fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.CREATE|fileIo.OpenMode.TRUNC);
      try{const count=await fileIo.write(file.fd,text);if(count!==new util.TextEncoder().encodeInto(text).length)throw new Error('short-write');await fileIo.fsync(file.fd);}finally{await fileIo.close(file);}
      await fileIo.rename(path+'.tmp',path);
    }).catch(()=>{});
  }
  record(event:DiagnosticEvent,outcome:DiagnosticOutcome,durationMs:number=0,count:number=0,code:number=0,live?:LiveReport):void {
    if(!EVENTS.includes(event)||!OUTCOMES.includes(outcome))return;
    const entry:DiagnosticEntry={at:new Date().toISOString(),event:event,outcome:outcome,durationMs:bounded(durationMs,3600000),count:bounded(count,1000000),code:bounded(code,2147483647)};
    if((event==='live_view'||event==='import_progress')&&live)entry.live=safeLiveReport(live);
    this.entries.push(entry);if(this.entries.length>120)this.entries.shift();
    this.persist();
    hilog.info(0x0000,'GuizhangDiag','event=%{public}s outcome=%{public}s ms=%{public}d count=%{public}d code=%{public}d',entry.event,entry.outcome,entry.durationMs,entry.count,entry.code);
  }
  snapshot():string {const report:DiagnosticReport={schema:1,privacy:'仅包含最近 120 条事件、结果、耗时、数量和数字错误码，不包含账单、截图、API Key、NAS Token 或接口地址。',events:this.entries};return JSON.stringify(report,null,2);}
  clear():void {this.setProbe(false);this.entries=[];this.persist();}
  async flush():Promise<void> {await this.saving;}
}
export const diagnostics=new Diagnostics();

/** Save only after the system picker grants a user-selected URI; never chooses a destination silently. */
export async function exportText(context:common.Context,name:string,text:string):Promise<boolean> {
  if(!name||name.length>120||/[\\/\x00-\x1f]/.test(name))throw new Error('导出文件名无效');
  const selected=await new picker.DocumentViewPicker(context).save({newFileNames:[name]});
  if(!selected.length)return false;
  const bytes=new util.TextEncoder().encodeInto(text);if(bytes.length>100*1024*1024)throw new Error('导出内容过大，请减少范围');
  const file=await fileIo.open(selected[0],fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
  try{
    let offset=0;while(offset<bytes.length){const chunk=bytes.slice(offset,Math.min(offset+256*1024,bytes.length));const count=await fileIo.write(file.fd,chunk.buffer);if(count<=0)throw new Error('导出未完整写入，请检查空间后重试');offset+=count;}
    await fileIo.fsync(file.fd);
  }finally{await fileIo.close(file);}
  return true;
}
export async function saveDiagnostic(context:common.Context):Promise<boolean> {return exportText(context,'归账-诊断-'+new Date().toISOString().slice(0,10)+'.json',diagnostics.snapshot());}
