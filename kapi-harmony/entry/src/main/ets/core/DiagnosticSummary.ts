export interface DiagnosticPoint { at:string; event:string; outcome:string; durationMs:number; }
interface Day { label:string; attempts:number; ok:number; total:number; }
export function diagnosticSummary(rows:DiagnosticPoint[],now:number):string {
  const days:Day[]=[];
  for(const row of rows){
    const date=new Date(row.at);
    if(!Number.isFinite(date.getTime())||date.getTime()>now||now-date.getTime()>7*86400000)continue;
    if(!['local_ocr','screen_capture'].includes(row.event)||row.outcome==='cancelled'||row.durationMs<=0)continue;
    const label=date.getFullYear()+'-'+String(date.getMonth()+1).padStart(2,'0')+'-'+String(date.getDate()).padStart(2,'0');
    let day=days.find((d:Day)=>d.label===label);
    if(!day){day={label:label,attempts:0,ok:0,total:0};days.push(day);}
    day.attempts++;if(row.outcome==='ok')day.ok++;
    day.total+=row.durationMs;
  }
  return days.sort((a:Day,b:Day)=>b.label.localeCompare(a.label)).map((d:Day)=>
    d.label+'   通过 '+d.ok+' / '+d.attempts+'   平均 '+Math.round(d.total/d.attempts)+' ms').join('\n')||'最近的日志中尚无识别耗时记录';
}
export function probeActive(start:number,now:number):boolean {
  return Number.isSafeInteger(start)&&start>0&&now>=start&&now-start<900000;
}
