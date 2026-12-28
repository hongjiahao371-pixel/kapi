// Launch hints are untrusted. They select UI only, never a screen capture or a write.
export function shortcutRoute(action:string):string {
  return ['entry','write','review','budget','album'].includes(action)?action:'';
}
export function shortcutWindowReady(start:number,now:number,backgroundAt:number,front:boolean):boolean {
  return [start,now,backgroundAt].every((v:number)=>Number.isSafeInteger(v)&&v>=0)&&!front&&
    backgroundAt>=start&&now-backgroundAt>=450&&now-start<=2400;
}
export function shortcutIssue(enabled:boolean,cloudOnly:boolean,busy:boolean,pending:number):string {
  if(!enabled)return '请先在快捷记账中授权截屏，再重新发起';
  if(cloudOnly)return '仅云端模式不截屏，请使用相册识别';
  if(busy)return '请先完成当前操作';
  if(pending>=5)return '已有 5 笔待核对，请先处理';
  return '';
}
// An in-progress edit, confirmation or import must never be replaced by a
// launcher event. A read-only queue is a common landing page after saving.
export function canShowQuickEntry(page:string):boolean {
  return ['账本','统计','设置','待核对','已记账单','快捷记账','截屏与实况窗','记账日历','诊断与反馈'].includes(page);
}
