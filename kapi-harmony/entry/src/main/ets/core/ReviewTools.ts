import {Ledger,LedgerRecord,str} from './Ledger';
import {localDate} from './Operations';
import {Rule,rules,conditions,matches,compareRules,specificity,editRule} from './CategoryIntelligence';

export interface RulePreview {
  total:number; effective:number; conflicts:number; unchanged:number; examples:LedgerRecord[];
}
// Deliberately match saved text only. No raw payment screens or private history leave the device.
export function previewRule(l:Ledger,r:Rule):RulePreview {
  const result:RulePreview={total:0,effective:0,conflicts:0,unchanged:0,examples:[]};
  const cats=l.active('category').filter((c:LedgerRecord)=>str(c,'ledger_id')===r.ledgerId);
  const target=cats.find((c:LedgerRecord)=>c.entity_id===r.categoryId);
  if(!target||!conditions(r))throw new Error('请填写规则条件并选择分类');
  const direction=str(target,'kind');
  const validIDs=new Set(cats.filter((c:LedgerRecord)=>str(c,'kind')===direction).map((c:LedgerRecord)=>c.entity_id));
  const competing=rules(l,r.ledgerId).filter((v:Rule)=>v.id!==r.id&&v.enabled&&validIDs.has(v.categoryId));
  const rank=specificity(r).join(',');
  for(const t of l.transactions()){
    if(str(t,'ledger_id')!==r.ledgerId||str(t,'direction')!==direction||str(t,'refund_of_id')||str(t,'to_account_id'))continue;
    const merchant=str(t,'merchant'),note=str(t,'note'),account=str(t,'account_id');
    if(!matches(r,merchant,note,'',direction,account,direction))continue;
    result.total++;
    const other=competing.filter((v:Rule)=>matches(v,merchant,note,'',direction,account,direction));
    if(other.some((v:Rule)=>compareRules(v,r)<0&&specificity(v).join(',')!==rank))continue;
    if(other.some((v:Rule)=>v.categoryId!==r.categoryId&&specificity(v).join(',')===rank)){result.conflicts++;continue;}
    result.effective++;
    if(str(t,'category_id')===r.categoryId)result.unchanged++;
    if(result.examples.length<3)result.examples.push(t);
  }
  return result;
}

export function changeRule(l:Ledger,book:string,expected:Rule,remove:boolean):void {
  const r=rules(l,book).find((v:Rule)=>v.id===expected.id);
  if(!r||JSON.stringify(r)!==JSON.stringify(expected))throw new Error('规则已变化，请重新核对');
  if(remove){l.edit('category_rule',r.id,{},true);return;}
  const before=JSON.stringify(r);
  r.enabled=!r.enabled;
  editRule(l,r,before);
}

// Shift a calendar date without guessing an uncertain receipt time or losing seconds.
export function billDay(at:number,now:number,offset:number):string {
  if(!Number.isSafeInteger(at)||at<=0||!Number.isSafeInteger(now)||![-1,0].includes(offset))throw new Error('请先选择交易时间');
  const clock=new Date(at),d=new Date(now);
  d.setDate(d.getDate()+offset);
  d.setHours(clock.getHours(),clock.getMinutes(),clock.getSeconds(),0);
  if(d.getHours()!==clock.getHours()||d.getMinutes()!==clock.getMinutes())throw new Error('请选择有效时间');
  return localDate(d.getTime());
}
