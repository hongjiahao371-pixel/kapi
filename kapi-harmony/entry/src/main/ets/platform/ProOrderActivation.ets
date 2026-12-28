import { verifyPro } from './ProLicense';
import { PRO_PRODUCT_ID, PRO_PRICE_MINOR } from '../core/ProPolicy';
interface PaidOrder {id:string;state:string;product_id:string;currency:string;amount_minor:number;activation_code:string;}
export async function verifiedOrderCode(response:string,expectedOrderID:string,key?:string):Promise<string>{
  if(!/^[a-f0-9]{32}$/.test(expectedOrderID)||response.length>32768)throw new Error('订单编号无效');
  const value=JSON.parse(response) as PaidOrder;
  if(!value||value.id!==expectedOrderID||value.state!=='PAID'||value.product_id!==PRO_PRODUCT_ID||value.currency!=='CNY'||value.amount_minor!==PRO_PRICE_MINOR||typeof value.activation_code!=='string')throw new Error('订单尚未通过支付核验');
  const info=key?await verifyPro(value.activation_code,key):await verifyPro(value.activation_code);
  if(info.id!=='order-'+expectedOrderID)throw new Error('权益与订单不匹配');return value.activation_code;
}
