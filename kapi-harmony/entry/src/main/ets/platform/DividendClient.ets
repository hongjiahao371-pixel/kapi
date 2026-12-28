import { http } from '@kit.NetworkKit';
import { validSymbol } from '../core/Finance';
import { investmentSection } from '../core/HoldingBatch';
import { DividendAnnouncement, parseFundAnnouncements, parseStockAnnouncements } from '../core/DividendAnnouncements';
export interface DividendFetch {symbol:string;rows:DividendAnnouncement[];error:string;}
/** Only public instrument codes are sent; no account, position, quantity or bill. */
export class DividendClient {
 private async one(symbol:string):Promise<DividendFetch>{
  const client=http.createHttp();try{const code=symbol.split(':')[1],fund=symbol.startsWith('FUND:')||investmentSection(symbol)==='ETF';const url=fund?'https://fundf10.eastmoney.com/fhsp_'+code+'.html':'https://datacenter-web.eastmoney.com/api/data/v1/get?reportName=RPT_SHAREBONUS_DET&columns=ALL&filter='+encodeURIComponent('(SECURITY_CODE="'+code+'")')+'&pageSize=100&pageNumber=1&sortColumns=EX_DIVIDEND_DATE&sortTypes=-1&source=WEB&client=WEB';
   const response=await client.request(url,{method:http.RequestMethod.GET,header:{'User-Agent':'Mozilla/5.0','Referer':fund?'https://fundf10.eastmoney.com/':'https://data.eastmoney.com/'},readTimeout:12000,connectTimeout:5000,expectDataType:http.HttpDataType.STRING});if(response.responseCode!==200)throw new Error('分红服务返回 HTTP '+response.responseCode);const body=response.result as string;if(body.length>2*1024*1024)throw new Error('分红响应过大');return {symbol:symbol,rows:fund?parseFundAnnouncements(symbol,body):parseStockAnnouncements(symbol,body),error:''};
  }catch(e){return {symbol:symbol,rows:[],error:(e as Error).message||'公告暂时无法获取，已有记录保留'};}finally{client.destroy();}
 }
 async fetch(symbols:string[]):Promise<DividendFetch[]>{if(symbols.length>50||symbols.some(s=>!validSymbol(s)))throw new Error('每次最多检查50只有效证券');const codes=Array.from(new Set(symbols)).sort(),result:DividendFetch[]=[];for(let i=0;i<codes.length;i+=3){const chunk=await Promise.all(codes.slice(i,i+3).map(async(s:string):Promise<DividendFetch>=>{const first=await this.one(s);return /timeout|network|HTTP (?:429|5\d\d)/i.test(first.error)?this.one(s):first;}));chunk.forEach(r=>result.push(r));}return result;}
}
