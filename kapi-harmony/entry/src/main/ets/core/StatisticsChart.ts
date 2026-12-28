import { CategoryAmount } from './PeriodStatistics';

// Same name-based colours and fallback palette as Android CategoryTone.
const tones:Record<string,string>={
  '餐饮':'#C04F38','交通':'#2E8B9E','购物':'#8E55A6','居住':'#3E9A63','娱乐':'#5B74D4',
  '医疗':'#DB8CA4','教育':'#D6A13C','通讯':'#7A6346','日用':'#AFBC74','人情':'#778496',
  '其他':'#4A435C','工资':'#2F6F5E','奖金':'#C9A227','兼职':'#7A6BA8','理财':'#3B6FA8','报销':'#9C7B4A'
};
const swatches:string[]=['#D9644A','#3E8E7E','#C98A2E','#6B7FD7','#B565A7','#4E9AA8',
  '#CE7B4E','#7A9A4B','#9A7BB5','#D08A9B','#6E8B8B','#8C8A7D'];
export function chartColor(path:string):string {
  const name=path.slice(path.lastIndexOf('/')+1);
  if(typeof tones[name]==='string')return tones[name];
  let hash=2166136261;
  for(let i=0;i<name.length;i++)hash=Math.imul(hash^name.charCodeAt(i),16777619)>>>0;
  return swatches[hash%swatches.length];
}
export function chartShare(value:number):string {
  if(!Number.isFinite(value)||value<=0)return '0%';
  if(value>=100)return '100%';
  return value<0.1?'<0.1%':Math.min(99.9,value).toFixed(1)+'%';
}
export interface RingBreakdown { values:number[]; colors:string[]; count:number; legend:CategoryAmount[]; }
export function ringBreakdown(rows:CategoryAmount[]):RingBreakdown {
  const positive=rows.filter((c:CategoryAmount)=>c.minor>0);
  // DataPanel accepts at most nine segments. Keep the full denominator even when
  // the tail is grouped, and leave the unabridged ranking available below.
  const n=positive.length>9?8:positive.length;
  const values=positive.slice(0,n).map((c:CategoryAmount)=>c.minor);
  const colors=positive.slice(0,n).map((c:CategoryAmount)=>chartColor(c.name));
  if(n<positive.length){
    values.push(positive.slice(n).reduce((sum:number,c:CategoryAmount)=>sum+c.minor,0));
    colors.push('#96A2B5');
  }
  return {values:values,colors:colors,count:positive.length,legend:positive.slice(0,3)};
}
export interface SignedBar { value:number; above:number; below:number; height:number; }
export function signedBars(values:number[]):SignedBar[] {
  const high=values.reduce((a:number,b:number)=>Math.max(a,b),0);
  const low=values.reduce((a:number,b:number)=>Math.min(a,b),0);
  const range=high-low;
  const above=range?88*high/range:88;
  return values.map((value:number):SignedBar=>({
    value:value,above:above,below:88-above,height:range?88*Math.abs(value)/range:0
  }));
}
