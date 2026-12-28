import { common } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { fileIo } from '@kit.CoreFileKit';
import { ExpensePlan, parseTracking, SavingsGoal, parseSavings } from '../core/PlanTracker';

// Separate per book and member. Keep both plans and temporary writes away from
// production ledger snapshots, exports and the NAS synchronization queue.
function location(ctx:common.Context,scope:string,savings:boolean=false):string{
  if(!/^[a-f0-9]{64}$/.test(scope))throw new Error('计划空间无效');
  return ctx.filesDir+(savings?'/savings-':'/tracker-')+scope+'.json';
}
async function readText(path:string):Promise<string>{
  if(!(await fileIo.access(path)))return '[]';
  const info=await fileIo.stat(path);
  if(!info.size||info.size>4*1024*1024)throw new Error('计划文件异常，已保留原件');
  return await fileIo.readText(path);
}
export async function readPlans(ctx:common.Context,scope:string):Promise<ExpensePlan[]>{
  return parseTracking(await readText(location(ctx,scope)));
}
export async function readSavings(ctx:common.Context,scope:string):Promise<SavingsGoal[]>{
  return parseSavings(await readText(location(ctx,scope,true)));
}
export async function writePlans(ctx:common.Context,scope:string,previous:ExpensePlan[],next:ExpensePlan[]):Promise<void>{
  const text=JSON.stringify(next);
  parseTracking(text);
  const old=await readPlans(ctx,scope);
  if(JSON.stringify(old)!==JSON.stringify(previous))throw new Error('计划已变更，请重新进入');
  await writeText(location(ctx,scope),text);
}
export async function writeSavings(ctx:common.Context,scope:string,previous:SavingsGoal[],next:SavingsGoal[]):Promise<void>{
  const text=JSON.stringify(next);
  parseSavings(text);
  const old=await readSavings(ctx,scope);
  if(JSON.stringify(old)!==JSON.stringify(previous))throw new Error('存钱计划已变更，请重新进入');
  await writeText(location(ctx,scope,true),text);
}
async function writeText(path:string,text:string):Promise<void>{
  const tmp=path+'.tmp';
  const file=await fileIo.open(tmp,fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.CREATE|fileIo.OpenMode.TRUNC);
  try{
    const written=await fileIo.write(file.fd,text);
    if(written!==new util.TextEncoder().encodeInto(text).length)throw new Error('计划未完整保存');
    await fileIo.fsync(file.fd);
  }finally{await fileIo.close(file);}
  await fileIo.rename(tmp,path);
}
