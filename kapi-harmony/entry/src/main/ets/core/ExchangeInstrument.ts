export interface ExchangeEntry {code:string;name:string;market:string;kind:string;}
export interface ExchangeMatch {automatic:ExchangeEntry|null;choices:ExchangeEntry[];}
export function normalizedSecurity(name:string):string{return name.normalize('NFKC').replace(/\s/g,'').toUpperCase().replace(/^(XD|XR|DR)/,'');}
export function codeMarket(code:string):string{return /^(60|68|50|51|52|53|56|58)\d{4}$/.test(code)?'SH':/^(00|30|15|16)\d{4}$/.test(code)?'SZ':'';}
interface SearchResponse {QuotationCodeTable:{Status:number;Data?:Record<string,string>[]};}
export function parseExchangeEntries(body:string):ExchangeEntry[]{if(body.length>500000)throw new Error('证券查询结果过大');const root=(JSON.parse(body) as SearchResponse).QuotationCodeTable;if(!root||root.Status!==0)throw new Error('证券名称服务暂不可用');const out:ExchangeEntry[]=[];(root.Data||[]).forEach(r=>{const market=String(r['MktNum'])==='0'?'SZ':String(r['MktNum'])==='1'?'SH':'';if(/^\d{6}$/.test(r['Code'])&&codeMarket(r['Code'])===market&&['AStock','Fund'].includes(r['Classify'])&&typeof r['Name']==='string'&&r['Name'].trim()&&!out.some(e=>e.code===r['Code']&&e.market===market))out.push({code:r['Code'],name:r['Name'],market:market,kind:r['Classify']});});return out.slice(0,8);}
export function matchExchange(name:string,code:string,entries:ExchangeEntry[]):ExchangeMatch {const key=normalizedSecurity(name),choices=entries.filter(e=>!code||e.code===code),exact=choices.filter(e=>normalizedSecurity(e.name)===key);return {automatic:exact.length===1&&key.length>=4&&!/…|\.{2,}/.test(name)?exact[0]:null,choices:choices};}

export interface ExchangeCatalog {updatedAt:string;entries:ExchangeEntry[];}
// A partial OCR label is only a search term. Even a unique prefix requires a tap.
export function localExchangeChoices(name:string,code:string,market:string,entries:ExchangeEntry[]):ExchangeEntry[] {
 const key=normalizedSecurity(name);
 if(!code&&key.length<2||code&&!/^\d{6}$/.test(code))return [];
 const exact:ExchangeEntry[]=[],prefix:ExchangeEntry[]=[];
 for(const e of entries){
  if(code&&e.code!==code||market&&market!=='EXCHANGE'&&market!==e.market)continue;
  const title=normalizedSecurity(e.name);
  if(!code&&title!==key&&!(key.length>=3&&title.startsWith(key)))continue;
  if(codeMarket(e.code)!==e.market)continue;
  if(title===key||code)exact.push(e);else prefix.push(e);
 }
 return exact.concat(prefix).filter((e,i,a)=>a.findIndex(v=>v.code===e.code&&e.market===v.market)===i).slice(0,6);
}
