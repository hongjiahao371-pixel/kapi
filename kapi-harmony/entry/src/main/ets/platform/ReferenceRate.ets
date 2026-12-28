import { http } from '@kit.NetworkKit';
import { RateQuote, rateURL, readRate } from '../core/AmountTools';
// Anonymous, opt-in quote. No receipt text, amount, identifier or account is sent.
export async function referenceRate(code:string,day:string):Promise<RateQuote>{
  const url=rateURL(code,day),client=http.createHttp();
  try{
    const response=await client.request(url,{method:http.RequestMethod.GET,connectTimeout:5000,readTimeout:8000,expectDataType:http.HttpDataType.STRING});
    if(response.responseCode!==200)throw new Error('参考汇率不可用');
    return readRate(response.result as string,code,day);
  }catch{throw new Error('暂时无法取得该日参考汇率，请手动填写或核对实际扣款');}
  finally{client.destroy();}
}
