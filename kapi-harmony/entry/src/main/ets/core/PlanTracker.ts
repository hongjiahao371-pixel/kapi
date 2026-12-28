import { Ledger, LedgerRecord, str, num, moneyText } from './Ledger';
import { familyEditable } from './Family';
import { refundable } from './BillReview';
import { importHash } from './ImportHash';
import { dueDates } from './MonthlyPlanner';
import { localDate } from './Operations';
import { safe } from './Finance';

// Private annotations of existing transactions. A plan must never adjust a transaction,
// a balance, the NAS queue, a budget or a previously linked refund.
export interface Repayment { income:string; minor:number; }
export interface ExpensePlan {
  expense:string;
  kind:string;
  total:number;
  first:string;
  periods:number;
  paid:number[];
  claims:Repayment[];
}
export interface PlanPeriod { index:number; due:string; amount:number; done:boolean; }
export interface PlanStatus {
  expense:string;
  kind:string;
  label:string;
  invalid:boolean;
  total:number;
  left:number;
  nextDate:string;
  installments:PlanPeriod[];
  claims:Repayment[];
}

export function trackerScope(namespace:string,book:string,space:string,member:string):string{
  if(!namespace||!book||!!space!==!!member)throw new Error('个人与家庭身份不匹配，请重新打开');
  return importHash(JSON.stringify([namespace,book,space,member]));
}

function validID(id:string):boolean{return typeof id==='string'&&id.length>0&&id.length<=256;}
function money(v:number):boolean{return Number.isSafeInteger(v)&&v>0;}
function splitDates(first:string,n:number,total:number):string[]{
  if(typeof first!=='string'||!Number.isInteger(n)||n<2||n>120||total<n)throw new Error('期数须在 2 到 120 之间，每期至少一分');
  const dates=dueDates(first,'MONTHLY',Number(first.slice(-2)),n);
  if(dates.length!==n)throw new Error('最后一期超出支持日期范围');
  return dates;
}

export function parseTracking(raw:string):ExpensePlan[]{
  if(typeof raw!=='string'||raw.length>1024*1024)throw new Error('计划文件超出允许范围');
  const plans=JSON.parse(raw) as ExpensePlan[];
  if(!Array.isArray(plans)||plans.length>1000)throw new Error('计划格式无效或超过 1000 项');
  const used=new Set<string>();
  for(const p of plans){
    if(!p||!validID(p.expense)||used.has(p.expense)||!money(p.total)||!Array.isArray(p.paid)||!Array.isArray(p.claims))
      throw new Error('计划数据有误或同一笔支出已关联');
    used.add(p.expense);
    if(p.kind==='分期'){
      splitDates(p.first,p.periods,p.total);
      if(p.claims.length||p.paid.length!==new Set(p.paid).size||p.paid.some((i:number)=>!Number.isInteger(i)||i<1||i>p.periods))
        throw new Error('分期进度无效');
    }else if(p.kind==='报销'){
      const seen=new Set<string>();
      let linked=0;
      for(const c of p.claims){
        if(!c||!validID(c.income)||seen.has(c.income)||!money(c.minor))throw new Error('同一笔到账已关联此支出或金额无效');
        seen.add(c.income);linked=safe(linked+c.minor);
      }
      if(linked>p.total||p.paid.length||p.first!==''||p.periods!==0)throw new Error('报销金额超出可报范围');
    }else throw new Error('计划类别无效');
  }
  return plans;
}

function candidate(l:Ledger,r:LedgerRecord,book:string,direction:string):boolean{
  return r.entity==='txn'&&!r.deleted&&str(r,'ledger_id')===book&&str(r,'direction')===direction&&
    !str(r,'refund_of_id')&&!str(r,'to_account_id')&&money(num(r,'amount_minor'))&&money(num(r,'occurred_at'))&&
    familyEditable(l,r,l.familyMemberID);
}

function sourceRow(l:Ledger,book:string,id:string,direction:string):LedgerRecord{
  const r=l.find('txn',id);
  if(!r||!candidate(l,r,book,direction))throw new Error('流水已变更或不属于当前成员，请重新选择');
  return r;
}
function net(l:Ledger,book:string,id:string):number{
  const value=refundable(l,sourceRow(l,book,id,'EXPENSE'));
  if(!money(value))throw new Error('这笔支出无剩余可分期或报销金额');
  return value;
}

export function trackerCandidates(l:Ledger,book:string,plans:ExpensePlan[],direction:string,query:string):LedgerRecord[]{
  const term=query.trim().toLowerCase();
  const used=new Set(plans.map((p:ExpensePlan)=>p.expense));
  return l.transactions().filter((r:LedgerRecord)=>{
    if(!candidate(l,r,book,direction)||used.has(r.entity_id))return false;
    return !term||[str(r,'merchant'),str(r,'note'),moneyText(num(r,'amount_minor')),localDate(num(r,'occurred_at')),r.entity_id]
      .some((s:string)=>s.toLowerCase().includes(term));
  });
}

export function expensePlan(l:Ledger,book:string,id:string,kind:string,first:string,n:number):ExpensePlan{
  const total=net(l,book,id);
  if(kind==='分期'&&first<localDate(num(sourceRow(l,book,id,'EXPENSE'),'occurred_at')).slice(0,10))
    throw new Error('首期不能早于消费日期');
  const p:ExpensePlan={expense:id,kind:kind,total:total,first:kind==='分期'?first:'',periods:kind==='分期'?n:0,paid:[],claims:[]};
  return parseTracking(JSON.stringify([p]))[0];
}

export function installments(p:ExpensePlan):PlanPeriod[]{
  if(p.kind!=='分期')return [];
  const dates=splitDates(p.first,p.periods,p.total);
  const base=Math.floor(p.total/p.periods),extra=p.total%p.periods;
  return dates.map((d:string,i:number):PlanPeriod=>({
    index:i+1,due:d,amount:base+(i<extra?1:0),done:p.paid.includes(i+1)
  }));
}

export function incomeRoom(l:Ledger,book:string,plans:ExpensePlan[],id:string):number{
  const income=sourceRow(l,book,id,'INCOME');
  let left=num(income,'amount_minor');
  for(const p of plans){
    for(const c of p.claims)if(c.income===id)left=safe(left-c.minor);
  }
  return left;
}

export function planStatus(l:Ledger,book:string,plans:ExpensePlan[],p:ExpensePlan):PlanStatus {
  const view:PlanStatus={expense:p.expense,kind:p.kind,label:'',invalid:true,total:0,left:0,nextDate:'',installments:[],claims:[]};
  try{
    const row=sourceRow(l,book,p.expense,'EXPENSE');
    view.label=(str(row,'merchant')||'未填商户')+' · '+localDate(num(row,'occurred_at')).slice(0,10);
    if(net(l,book,p.expense)!==p.total)return view;
    if(p.kind==='分期'&&p.first<localDate(num(row,'occurred_at')).slice(0,10))return view;
    let settled=0;
    for(const c of p.claims){
      const income=sourceRow(l,book,c.income,'INCOME');
      if(incomeRoom(l,book,plans,c.income)<0||num(income,'occurred_at')<num(row,'occurred_at'))return view;
      settled=safe(settled+c.minor);
    }
    view.installments=installments(p);
    for(const i of view.installments){
      if(i.done)settled=safe(settled+i.amount);
      else if(!view.nextDate)view.nextDate=i.due;
    }
    view.left=p.total-settled;view.total=p.total;view.invalid=false;view.claims=p.claims;
  }catch{return view;}
  return view;
}

// Always operate on a fresh copy and re-check original attribution and the shared
// income allocation cap after changes. Unlinking an invalid annotation is allowed.
export function changePlan(l:Ledger,book:string,plans:ExpensePlan[],expense:string,action:string,income:string,value:number):ExpensePlan[]{
  const copy=parseTracking(JSON.stringify(plans));
  const p=copy.find((v:ExpensePlan)=>v.expense===expense);
  if(!p)throw new Error('计划已变化，请重新打开');
  if(action==='remove')return copy.filter((v:ExpensePlan)=>v.expense!==expense);
  if(action==='unlink'&&p.kind==='报销'){
    p.claims=p.claims.filter((c:Repayment)=>c.income!==income);
    return copy;
  }
  const status=planStatus(l,book,copy,p);
  if(status.invalid)throw new Error('关联流水已变化，请重新核对');
  if(p.kind==='分期'&&['paid','undo'].includes(action)){
    if(!Number.isInteger(value)||value<1||value>p.periods)throw new Error('期数无效');
    if(action==='paid'&&!p.paid.includes(value))p.paid.push(value);
    if(action==='undo')p.paid=p.paid.filter((n:number)=>n!==value);
  }else if(action==='link'&&p.kind==='报销'){
    if(!money(value)||value>status.left||value>incomeRoom(l,book,copy,income))throw new Error('不能超过待报金额或这笔到账未分配金额');
    if(num(sourceRow(l,book,income,'INCOME'),'occurred_at')<num(sourceRow(l,book,expense,'EXPENSE'),'occurred_at'))
      throw new Error('到账时间早于消费时间');
    p.claims.push({income:income,minor:value});
  }else throw new Error('请选择可用的操作');
  return parseTracking(JSON.stringify(copy));
}

// A savings goal is a manually entered balance snapshot, never a deposit instruction.
export interface SavingsGoal { id:string; title:string; target:number; deadline:string; saved:number; }

export function parseSavings(text:string):SavingsGoal[]{
  if(typeof text!=='string'||text.length>128*1024)throw new Error('存钱计划文件无效');
  const items=JSON.parse(text) as SavingsGoal[];
  if(!Array.isArray(items)||items.length>100)throw new Error('存钱计划格式无效或超过 100 项');
  const known=new Set<string>();
  for(const g of items){
    if(!g||!validID(g.id)||known.has(g.id)||typeof g.title!=='string'||!g.title.trim()||g.title.length>40||
      typeof g.deadline!=='string'||!money(g.target)||g.target>99999999999||
      !Number.isSafeInteger(g.saved)||g.saved<0||g.saved>99999999999)
      throw new Error('请核对名称、目标及已存金额');
    dueDates(g.deadline,'ONCE',0,1);
    known.add(g.id);
  }
  return items;
}
export function changeSavings(items:SavingsGoal[],input:SavingsGoal,action:string):SavingsGoal[]{
  const next=parseSavings(JSON.stringify(items));
  const at=next.findIndex((g:SavingsGoal)=>g.id===input.id);
  if(action==='create'&&at<0)next.unshift(input);
  else if(action==='remove'&&at>=0)next.splice(at,1);
  else if(action==='update'&&at>=0)next[at]=input;
  else throw new Error('计划已变化，请重新打开');
  return parseSavings(JSON.stringify(next));
}
export function savingsStatus(goal:SavingsGoal,today:string):string{
  if(goal.saved>=goal.target)return '已达成'+(goal.saved>goal.target?' · 超出 ¥'+moneyText(goal.saved-goal.target):'');
  return (goal.deadline<today?'已到期':goal.deadline===today?'今天到期':'进行中')+' · 还差 ¥'+moneyText(goal.target-goal.saved);
}
