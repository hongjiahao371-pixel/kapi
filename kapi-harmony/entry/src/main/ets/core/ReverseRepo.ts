import { Ledger, str } from './Ledger';
import { decimalText, safe, signedMoney } from './Finance';
import { chinaDay, dayTime, plusDays } from './InvestmentDates';
import { importHash } from './ImportHash';
import { OCRLine } from './OCRLayout';
export interface ReverseRepo {id:string;accountId:string;market:string;term_days:number;trade_date:string;available_date:string;withdrawable_date?:string|null;principal_minor:number;rate_percent:string;expected_interest_minor:number;actual_interest_minor?:number|null;settled_date?:string|null;reference:string;source:string;}
export interface RepoCandidate {market:string;termDays:number;tradeDate:string;availableDate:string;withdrawableDate:string;principalMinor:number|null;ratePercent:string;interestMinor:number|null;warnings:string[];availableRelative:string;withdrawableRelative:string;}
export function repoName(r:ReverseRepo):string{return (r.market==='SH'?'沪市':'深市')+r.term_days+'天期';}
export function repoKey(r:ReverseRepo,review:boolean=false):string{return [r.accountId,r.market,String(r.term_days),r.trade_date].concat(review?[]:[r.available_date]).concat([String(r.principal_minor),decimalText(r.rate_percent),r.reference.trim()]).join('|');}
function repoTerms(r:ReverseRepo):string {
 return JSON.stringify([r.accountId,r.market,String(r.term_days),r.trade_date,String(r.principal_minor),decimalText(r.rate_percent)]);
}
export function repoID(r:ReverseRepo):string{return 'repo:'+importHash(repoKey(r));}
export function validateRepo(r:ReverseRepo):void{
 if(!r||['id','accountId','market','trade_date','available_date','rate_percent','reference','source'].some(k=>typeof (r as unknown as Record<string,unknown>)[k]!=='string')||!r.id.trim()||!r.accountId.trim()||!['SH','SZ'].includes(r.market)||!Number.isInteger(r.term_days)||r.term_days<1||r.term_days>365)throw new Error('请核对逆回购账户、市场与期限');
 if([r.withdrawable_date,r.settled_date].some(v=>v!=null&&(typeof v!=='string'||!v.trim())))throw new Error('逆回购日期格式无效');
 const start=dayTime(r.trade_date),available=dayTime(r.available_date);if(available<=start||available>start+730*86400000||r.withdrawable_date&&dayTime(r.withdrawable_date)<available)throw new Error('请核对交易日、可用日与可取日');
 if(!Number.isSafeInteger(r.principal_minor)||r.principal_minor<1||r.principal_minor>99999999999||!Number.isSafeInteger(r.expected_interest_minor)||Math.abs(r.expected_interest_minor)>99999999999||!/^\d+(\.\d{1,8})?$/.test(r.rate_percent)||Number(decimalText(r.rate_percent))>100||r.reference.length>120||r.source.length>200)throw new Error('本金、利率或到期收益无效');
 if((r.actual_interest_minor==null)!==(r.settled_date==null))throw new Error('实际到账收益与到账日期需一起填写');if(r.actual_interest_minor!=null&&(!Number.isSafeInteger(r.actual_interest_minor)||Math.abs(r.actual_interest_minor)>99999999999)||r.settled_date&&dayTime(r.settled_date)<available)throw new Error('到账收益或到账日期无效');
}
export function repos(l:Ledger,account:string=''):ReverseRepo[]{return l.active('investment_repo').map(row=>{const r=JSON.parse(str(row,'payload')) as ReverseRepo;if(r.reference===undefined)r.reference='';if(r.source===undefined)r.source='用户核对';if(r.id!==row.entity_id)throw new Error('逆回购身份无效');validateRepo(r);return r;}).filter(r=>!account||r.accountId===account);}
export function saveRepos(l:Ledger,records:ReverseRepo[],importing:boolean=false,today:string=chinaDay()):void {
 if(!records.length||records.length>50)throw new Error('请选择1–50笔逆回购');
 dayTime(today);
 records.forEach(r=>{
  validateRepo(r);
  if(r.trade_date>today||r.settled_date&&r.settled_date>today)throw new Error('交易日及实际到账日不能在未来');
  const a=l.find('account',r.accountId);
  if(!a||a.deleted||str(a,'kind')!=='INVESTMENT'||str(a,'currency')!=='CNY')throw new Error('请选择有效人民币投资账户');
 });
 const ids=new Set(records.map(r=>r.id)),keys=new Set(records.map(r=>repoKey(r,true)));
 if(ids.size!==records.length||keys.size!==records.length)throw new Error('所选逆回购重复，请核对或补充不同流水标记');
 // Keep the persisted ID compatible with Android. A changed screenshot date is
 // not evidence of a second contract, even when the older one is settled.
 const existing=repos(l);
 const originalIDs=new Set(existing.map(r=>r.id));
 const noRef=new Set(records.filter(r=>!r.reference.trim()&&(importing||!originalIDs.has(r.id))).map(r=>repoTerms(r)));
 for(const prior of existing){
  if(noRef.has(repoTerms(prior)))throw new Error('已有同类逆回购，请核对原记录。确为另一笔时填写不同流水标记');
  if(!importing&&ids.has(prior.id)){
   if(prior.accountId!==records.find(r=>r.id===prior.id)!.accountId)throw new Error('已有逆回购不能更换账户');
   continue;
  }
  if(ids.has(prior.id)||keys.has(repoKey(prior,true)))throw new Error('已有同日同额同利率的逆回购，请核对原记录；不同交易需补充流水标记');
 }
 const work=l.clone();
 records.forEach(r=>{
  const payload=JSON.stringify(r),prior=work.find('investment_repo',r.id);
  if(prior&&!prior.deleted&&str(prior,'payload')===payload)return;
  work.edit('investment_repo',r.id,{payload:payload});
 });
 l.state=work.state;
}
export function settleRepo(l:Ledger,id:string,net:number,date:string,today:string=chinaDay()):void {const r=repos(l).find(v=>v.id===id);if(!r)throw new Error('逆回购不存在');if(r.settled_date){if(r.actual_interest_minor!==net||r.settled_date!==date)throw new Error('已经确认到账，修改请进入编辑');return;}saveRepos(l,[{...r,actual_interest_minor:net,settled_date:date}],false,today);}
export function repoStatus(r:ReverseRepo,today:string=chinaDay()):string {
 return r.settled_date&&r.settled_date<=today?'已确认到账':r.available_date<=today?'到期待核对':'未到期';
}
export interface RepoSummary {pendingPrincipal:number;expectedInterest:number;maturedExpected:number;confirmedInterest:number;}
export function repoSummary(rows:ReverseRepo[],today:string=chinaDay()):RepoSummary {
 dayTime(today);
 const ids=new Set<string>(),keys=new Set<string>();
 const s:RepoSummary={pendingPrincipal:0,expectedInterest:0,maturedExpected:0,confirmedInterest:0};
 for(const r of rows){
  validateRepo(r);
  if(r.trade_date>today)continue;
  const key=repoKey(r,true);
  if(ids.has(r.id)||keys.has(key))throw new Error('逆回购记录重复，请核对流水标记后再汇总');
  ids.add(r.id);keys.add(key);
  if(r.settled_date&&r.settled_date<=today){
   s.confirmedInterest=safe(s.confirmedInterest+r.actual_interest_minor!);
  }else{
   s.pendingPrincipal=safe(s.pendingPrincipal+r.principal_minor);
   s.expectedInterest=safe(s.expectedInterest+r.expected_interest_minor);
   if(r.available_date<=today)s.maturedExpected=safe(s.maturedExpected+r.expected_interest_minor);
  }
 }
 return s;
}
function normalizeDate(raw:string):string {const m=raw.match(/^(\d{4})[-/年](\d{1,2})[-/月](\d{1,2})日?$/);if(!m)return '';const d=m[1]+'-'+m[2].padStart(2,'0')+'-'+m[3].padStart(2,'0');try{dayTime(d);return d;}catch{return '';}}
export function resolveRepoDates(c:RepoCandidate,screenshotDate:string):RepoCandidate {
 dayTime(screenshotDate);
 const resolve=(raw:string,absolute:string):string=>{
  if(!raw)return absolute;
  const offset=['今天','明天','后天'].indexOf(raw);
  if(offset<0)throw new Error('相对日期无效，请核对截图');
  const date=plusDays(screenshotDate,offset);dayTime(date);return date;
 };
 const warnings=c.warnings.filter(w=>!w.startsWith('相对日期按截图日期')&&!w.startsWith('含相对日期'));
 if(c.availableRelative||c.withdrawableRelative)warnings.push('相对日期按截图日期 '+screenshotDate+' 换算，请核对');
 return {...c,availableDate:resolve(c.availableRelative,c.availableDate),withdrawableDate:resolve(c.withdrawableRelative,c.withdrawableDate),warnings};
}
export function parseRepos(input:OCRLine[]):RepoCandidate[]{
 if(input.length>3000)throw new Error('截图内容过多');const lines=input.map(l=>({...l,text:l.text.normalize('NFKC').replace(/\s/g,'').replace(/[−﹣–]/g,'-')})),text=lines.map(l=>l.text).join('\n');if(!text.includes('逆回购')||!text.includes('到期收益')||!/(本金|本全)/.test(text)||!text.includes('利率'))return [];
 const header=lines.find(l=>l.text.includes('到期收益'));if(!header)return [];const cy=(l:OCRLine):number=>l.top+l.height/2,weight=(s:string):number=>Array.from(s).reduce((n,c)=>n+(c.charCodeAt(0)>255?1:0.55),0);
 const labels=lines.filter(l=>Math.abs(cy(l)-cy(header))<Math.max(l.height,header.height));const anchor=(regex:RegExp):number=>{for(const l of labels){const m=l.text.match(regex);if(m&&m.index!==undefined)return l.left+l.width*(weight(l.text.slice(0,m.index))+weight(m[0])/2)/Math.max(1,weight(l.text));}return -1;};const a=anchor(/可用\/可取/),p=anchor(/(?:本金|本全)\/利率/),g=anchor(/到期收益/);if(!(a>0&&a<p&&p<g))return [];const boundaries=[a*0.65,(a+p)/2,(p+g)/2],product=/([沪深滬])市(\d{1,3})[天无夭]期/;
 const names=lines.filter(l=>l.top>header.top+header.height&&l.left<boundaries[0]&&product.test(l.text)).sort((a,b)=>a.top-b.top);
 if(names.length>50)throw new Error('一张截图最多50笔逆回购');
 const unique=(values:string[]):string[]=>Array.from(new Set(values));
 // OCR may wrap the 月 suffix onto the next line. Treat the year/month
 // fragment in the product column as a boundary before reading the subtotal.
 const totals=lines.filter(l=>/累计收益|本月收益|小计|合计/.test(l.text)||
  l.left<boundaries[0]&&/^\d{4}年\d{1,2}(?:月(?:[+-]?[\d,]+\.\d{1,2})?)?$/.test(l.text));
 return names.map((name,index)=>{
  const match=name.text.match(product)!;
  let end=Math.min(names[index+1]?.top||Infinity,name.top+Math.max(name.height,header.height)*4);
  for(const total of totals)if(total.top>name.top)end=Math.min(end,total.top);
  const cells:string[][]=[[],[],[],[]],dateRows:string[][]=[[],[]];
  lines.filter(l=>cy(l)>=name.top&&cy(l)<end).sort((a,b)=>cy(a)-cy(b)||a.left-b.left).forEach(l=>{
   for(const m of l.text.matchAll(/今天|明天|后天|\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?|[+-]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,8})?%?/g)){
    const x=l.left+l.width*(weight(l.text.slice(0,m.index))+weight(m[0])/2)/Math.max(1,weight(l.text));
    if(x>header.left+header.width+30)continue;
    const col=boundaries.filter(b=>x>=b).length;
    cells[col].push(m[0]);
    // The lower date remains the withdrawal date even if OCR lost the top cell.
    if(col===1){
     const day=normalizeDate(m[0])||(['今天','明天','后天'].includes(m[0])?m[0]:'');
     if(day)dateRows[cy(l)>cy(name)+name.height*0.8?1:0].push(day);
    }
   }
  });
  const amount=(col:number):number|null=>{
   const values=unique(cells[col].filter(s=>s.includes('.')&&!s.endsWith('%')).map(s=>s.replace(/,/g,'')));
   if(values.length!==1)return null;
   try{return signedMoney(values[0]);}catch{return null;}
  };
  const dates=dateRows.map(row=>unique(row)).map(row=>row.length===1?row[0]:'');
  const starts=unique(cells[0].map(normalizeDate).filter(Boolean)),rates=unique(cells[2].filter(s=>s.endsWith('%')).map(s=>s.slice(0,-1)));
  const warnings=['请按券商显示核对净收益，不按名义天数推算收益'];
  if(dates.some(s=>s&&!normalizeDate(s)))warnings.push('含相对日期，请先确认截图日期');
  if(!dates[0])warnings.push('可用日缺失或不明确，请核对原图');
  return {market:match[1]==='深'?'SZ':'SH',termDays:Number(match[2]),tradeDate:starts.length===1?starts[0]:'',
   availableDate:normalizeDate(dates[0]),withdrawableDate:normalizeDate(dates[1]),principalMinor:amount(2),
   ratePercent:rates.length===1?rates[0]:'',interestMinor:amount(3),
   availableRelative:normalizeDate(dates[0])?'':dates[0],withdrawableRelative:normalizeDate(dates[1])?'':dates[1],warnings};
 });
}
export const REPO_PROMPT='只提取逆回购单笔记录列表，忽略累计收益、本月收益、月度小计、广告。不得计算或猜日期、本金、利率和到期收益；今天/明天/后天保留为相对日期。仅返回JSON {"page_kind":"REVERSE_REPO_RECORDS","rows":[{"market":"SH或SZ或空","termDays":1,"tradeDate":"YYYY-MM-DD或空","availableDate":"YYYY-MM-DD或空","withdrawableDate":"YYYY-MM-DD或空","principal":"元字符串或空","ratePercent":"百分数数字字符串或空","interest":"元字符串或空","availableRelative":"今天/明天/后天或空","withdrawableRelative":"今天/明天/后天或空"}]}。本金不是支出。';
interface CloudRepoRow {market?:string;termDays?:number;tradeDate?:string;availableDate?:string;withdrawableDate?:string;principal?:string;ratePercent?:string;interest?:string;availableRelative?:string;withdrawableRelative?:string;}
export function parseCloudRepos(raw:string):RepoCandidate[]{if(raw.length>500000)throw new Error('云端逆回购响应过大');const doc=JSON.parse(raw.replace(/^```(?:json)?\s*/,'').replace(/\s*```$/,'')) as {page_kind:string;rows:CloudRepoRow[]};if(!doc||doc.page_kind!=='REVERSE_REPO_RECORDS'||!Array.isArray(doc.rows)||doc.rows.length>50)throw new Error('云端未返回逆回购记录');const text=(v:string|undefined):string=>v===undefined||v===null?'':typeof v==='string'?v.trim():'';const money=(v:string|undefined):number|null=>{const s=text(v);if(!s)return null;try{return signedMoney(s);}catch{return null;}};return doc.rows.map(r=>{if(!r||typeof r!=='object'||Array.isArray(r))throw new Error('云端逆回购行格式无效');const date=(v:string|undefined):string=>{const s=text(v);try{dayTime(s);return s;}catch{return '';}};return {market:['SH','SZ'].includes(r.market||'')?r.market!:'',termDays:Number.isInteger(r.termDays)&&r.termDays!>=1&&r.termDays!<=365?r.termDays!:0,tradeDate:date(r.tradeDate),availableDate:date(r.availableDate),withdrawableDate:date(r.withdrawableDate),principalMinor:money(r.principal),ratePercent:/^\d+(\.\d{1,8})?$/.test(text(r.ratePercent))?text(r.ratePercent):'',interestMinor:money(r.interest),availableRelative:['今天','明天','后天'].includes(text(r.availableRelative))?text(r.availableRelative):'',withdrawableRelative:['今天','明天','后天'].includes(text(r.withdrawableRelative))?text(r.withdrawableRelative):'',warnings:['云端识别结果，请逐项核对；不计算缺失字段或推算实际净收益']};});}
