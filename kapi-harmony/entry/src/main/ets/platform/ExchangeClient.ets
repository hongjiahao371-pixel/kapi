import { http } from '@kit.NetworkKit';
import { ExchangeMatch, ExchangeEntry, normalizedSecurity, matchExchange, parseExchangeEntries } from '../core/ExchangeInstrument';
export class ExchangeClient {
 private async read(term:string):Promise<ExchangeEntry[]>{const client=http.createHttp();try{const response=await client.request('https://searchapi.eastmoney.com/api/suggest/get?input='+encodeURIComponent(term)+'&type=14&count=8',{method:http.RequestMethod.GET,readTimeout:12000,connectTimeout:5000,expectDataType:http.HttpDataType.STRING});if(response.responseCode!==200)throw new Error('证券查询暂不可用，可手填代码和市场');return parseExchangeEntries(response.result as string);}finally{client.destroy();}}
 async match(name:string,code:string):Promise<ExchangeMatch>{const term=/^\d{6}$/.test(code)?code:normalizedSecurity(name);if(term.length<2||term.length>100)throw new Error('请补充名称或六位代码');let rows=await this.read(term);if(!rows.length&&!code){for(const s of [term.slice(0,-1),term.slice(0,2)]){if(s.length<2)continue;rows=await this.read(s);if(rows.length)break;}}return matchExchange(name,code,rows);}
}
