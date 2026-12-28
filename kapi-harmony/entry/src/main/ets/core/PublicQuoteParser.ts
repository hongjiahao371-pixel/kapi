import { Quote, validQuote, validSymbol } from './Finance';
interface FundPoint {x:number;y:number;}
interface EastEntry {klines?:string[];code?:string;}
interface EastResponse {rc:number;data?:EastEntry;}
interface TencentEntry {day?:string[][];}
interface TencentResponse {code:number;data:Record<string,TencentEntry>;}
export function shanghaiDay(at:number):string {return new Date(at+8*3600000).toISOString().slice(0,10);}
function checked(q:Quote,now:number):Quote {if(!validQuote(q,now))throw new Error('行情价格或日期无效');return q;}
export function freshQuote(q:Quote,now:number=Date.now()):boolean {return q.source!=='手动报价'&&!q.error&&q.fetched_at>0&&now>=q.fetched_at&&now-q.fetched_at<900000&&validQuote(q,now);}
export function parseFundQuote(symbol:string,body:string,now:number=Date.now()):Quote {
 if(!validSymbol(symbol)||!symbol.startsWith('FUND:')||body.length>8*1024*1024)throw new Error('基金行情格式无效');
 const match=/\bvar\s+Data_netWorthTrend\s*=\s*(\[[\s\S]*?\])\s*;/.exec(body);if(!match)throw new Error('净值字段缺失');
 const points=JSON.parse(match[1]) as FundPoint[];if(!Array.isArray(points)||points.length===0||points.some((p:FundPoint)=>!p||!Number.isSafeInteger(p.x)||p.x<=0||typeof p.y!=='number'||!Number.isFinite(p.y)||p.y<=0))throw new Error('基金净值数据无效');
 const last=points.slice().sort((a:FundPoint,b:FundPoint)=>b.x-a.x)[0];return checked({symbol:symbol,price:String(last.y),date:shanghaiDay(last.x),source:'天天基金公开净值',fetched_at:now},now);
}
export function parseStockQuote(symbol:string,body:string,tencent:boolean=false,now:number=Date.now()):Quote {
 if(!validSymbol(symbol)||symbol.startsWith('FUND:')||body.length>8*1024*1024)throw new Error('股票行情格式无效');let rows:string[][]=[];
 if(tencent){const root=JSON.parse(body) as TencentResponse;if(!root||root.code!==0||!root.data)throw new Error('股票行情格式异常');rows=root.data[symbol.replace(':','').toLowerCase()]?.day||[];}
 else {const root=JSON.parse(body) as EastResponse;if(!root||root.rc!==0||!root.data||root.data.code&&root.data.code!==symbol.slice(3))throw new Error('股票行情代码或格式异常');rows=(root.data.klines||[]).map((v:string)=>v.split(','));}
 const today=shanghaiDay(now),clock=new Date(now+8*3600000),minutes=clock.getUTCHours()*60+clock.getUTCMinutes();
 const eligible=rows.filter((r:string[])=>Array.isArray(r)&&r.length>=3&&/^\d{4}-\d{2}-\d{2}$/.test(r[0])&&(r[0]<today||r[0]===today&&minutes>=915)).sort((a:string[],b:string[])=>b[0].localeCompare(a[0]));
 if(!eligible.length)throw new Error('暂无已收盘的不复权股票价格');const last=eligible[0];return checked({symbol:symbol,price:last[2],date:last[0],source:tencent?'腾讯证券公开收盘价':'东方财富公开收盘价',fetched_at:now},now);
}
