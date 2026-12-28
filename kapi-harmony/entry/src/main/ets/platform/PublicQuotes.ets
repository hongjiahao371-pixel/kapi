import { http } from '@kit.NetworkKit';
import { Quote, validSymbol } from '../core/Finance';
import { parseFundQuote, parseStockQuote } from '../core/PublicQuoteParser';
// Foreground phone requests transmit only public instrument codes, never account or holding data.
export class PublicQuoteClient {
 private async read(url:string,referer:string,timeout:number=12000):Promise<string> {
  const client=http.createHttp();try{const response=await client.request(url,{method:http.RequestMethod.GET,header:{'User-Agent':'Mozilla/5.0','Referer':referer},readTimeout:timeout,connectTimeout:timeout,expectDataType:http.HttpDataType.STRING});if(response.responseCode!==200)throw new Error('行情服务返回异常，请稍后重试');const text=response.result as string;if(text.length>8*1024*1024)throw new Error('行情响应过大');return text;}finally{client.destroy();}
 }
 private async one(symbol:string):Promise<Quote> {
  const parts=symbol.split(':'),market=parts[0],code=parts[1];
  try{
   if(market==='FUND')return parseFundQuote(symbol,await this.read('https://fund.eastmoney.com/pingzhongdata/'+code+'.js','https://fund.eastmoney.com/'));
   try{return parseStockQuote(symbol,await this.read('https://push2his.eastmoney.com/api/qt/stock/kline/get?secid='+(market==='SH'?'1':'0')+'.'+code+'&fields1=f1,f2,f3,f4,f5,f6&fields2=f51,f52,f53,f54,f55,f56&klt=101&fqt=0&end=20500101&lmt=5','https://quote.eastmoney.com/',3000));}catch{}
   return parseStockQuote(symbol,await this.read('https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param='+market.toLowerCase()+code+',day,,,5,','https://gu.qq.com/'),true);
  }catch(error){return {symbol:symbol,source:'手机公开行情',fetched_at:0,error:'行情更新失败，请检查网络或稍后重试；已有报价会保留'};}
 }
 async fetch(symbols:string[]):Promise<Quote[]> {
  if(symbols.length>50||symbols.some((s:string)=>!validSymbol(s)))throw new Error('行情代码格式无效或数量超过 50');
  const codes=Array.from(new Set(symbols)).sort(),result:Quote[]=[];for(let offset=0;offset<codes.length;offset+=3){const chunk=await Promise.all(codes.slice(offset,offset+3).map((s:string)=>this.one(s)));chunk.forEach((q:Quote)=>result.push(q));}return result;
 }
}
