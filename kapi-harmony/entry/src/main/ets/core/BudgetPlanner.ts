import { Budget, budgets, budgetUsage, saveBudget } from './Finance';
import { Ledger, str } from './Ledger';
import { Recurring, recurring, saveRecurring, matchesReminder } from './Operations';

export interface BudgetLine {
  id:string;
  category:string;
  budget?:Budget;
  used:number;
}

export interface BudgetBoard {
  total:BudgetLine;
  lines:BudgetLine[];
}

export function budgetBoard(l:Ledger,ledger:string,month:string):BudgetBoard {
  const usage=budgetUsage(l,ledger,month);
  const total:BudgetLine={id:'total',category:'',used:Math.max(0,usage.total)};
  const lines:BudgetLine[]=[],configured=new Set<string>();
  for(const item of budgets(l,ledger,month)){
    const id=item.categoryId||'';
    if(!id&&!total.budget)total.budget=item;
    else lines.push({id:'saved-'+item.id,category:id,budget:item,used:id?Math.max(0,usage.categories.get(id)||0):total.used});
    configured.add(id);
  }
  // Show both configured subcategories (including old snapshots) and the top
  // categories with net spending, without adding child caps into the total.
  for(const cat of l.active('category')){
    if(str(cat,'ledger_id')!==ledger||str(cat,'kind')!=='EXPENSE'||str(cat,'parent_id')||configured.has(cat.entity_id))continue;
    const used=usage.categories.get(cat.entity_id)||0;
    if(used>0)lines.push({id:'open-'+cat.entity_id,category:cat.entity_id,used:used});
  }
  lines.sort((a:BudgetLine,b:BudgetLine)=>(b.budget?.amountMinor||0)-(a.budget?.amountMinor||0)||b.used-a.used||a.id.localeCompare(b.id));
  return {total:total,lines:lines};
}

// Android BudgetScreen.budgetId omits L1 only in the personal default
// ledger. Use the stored id when editing a legacy row or a mapped snapshot.
export function newBudgetID(ledger:string,month:string,category:string,shared:boolean):string {
  const scope=ledger==='L1'&&!shared?'':ledger+'-';
  return 'b-'+scope+month+'-'+(category||'total');
}

export function applyBudget(l:Ledger,b:Budget,previous?:Budget):void {
  const rows=budgets(l,b.ledgerId,b.month);
  if(previous&&(b.id!==previous.id||b.categoryId!==previous.categoryId||!rows.some((v:Budget)=>v.id===b.id&&v.categoryId===b.categoryId&&v.amountMinor===previous.amountMinor)))
    throw new Error('预算已变化，请重新核对');
  if(rows.some((v:Budget)=>(v.categoryId||'')===(b.categoryId||'')&&v.id!==previous?.id))throw new Error('已有同月同分类预算，请核对后再修改');
  if(!previous){
    const existing=l.find('budget',b.id);
    if(existing){
      const old=JSON.parse(str(existing,'payload')) as Budget;
      if(!existing.deleted||old.month!==b.month||old.ledgerId!==b.ledgerId||old.categoryId!==b.categoryId)
        throw new Error('预算已变化，请重新核对');
    }
  }
  saveBudget(l,b);
}

export function orderedReminders(l:Ledger):Recurring[]{
  return recurring(l).sort((a:Recurring,b:Recurring)=>Number(b.enabled)-Number(a.enabled)||a.nextDate.localeCompare(b.nextDate));
}

export function applyReminder(l:Ledger,input:Recurring,previous?:Recurring):void {
  const row=l.find('recurring',input.id);
  if(previous){
    if(input.id!==previous.id||!matchesReminder(row,previous))
      throw new Error('计划已发生变化，请重新核对');
  }else if(row)throw new Error('计划已存在，请重新核对');
  const unchanged=previous&&previous.nextDate===input.nextDate&&previous.frequency===input.frequency;
  const value:Recurring={
    id:input.id,title:input.title.trim(),amountMinor:input.amountMinor,nextDate:input.nextDate,
    frequency:input.frequency,enabled:unchanged&&previous?previous.enabled:true,
    lastNotifiedDate:unchanged&&previous?previous.lastNotifiedDate:null,
    anchorDay:unchanged&&previous&&previous.anchorDay?previous.anchorDay:Number(input.nextDate.slice(8,10))
  };
  saveRecurring(l,value);
}
