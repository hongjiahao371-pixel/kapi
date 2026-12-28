import { receiptCurrency } from './AmountTools';
import { moneyText, parseMoney } from './Ledger';
import { Receipt } from './Receipt';

export interface BallSummary {title:string;content:string;}

// The NORMAL ball has two short lines. Count ASCII as half width.
// The second line fits six full-width characters plus a middle dot.
// Restrict untrusted labels to simple, single-line text so
// no control characters or direction overrides can obscure the amount.
function shortLabel(value:string,limit:number,fallback:string):string {
  const text=value.replace(/[^a-zA-Z0-9\u3400-\u9fff\u3040-\u30ff\uac00-\ud7a3＆&· -]/g,' ')
    .replace(/\s+/g,' ').trim();
  if(!text||/[0-9]{7,}|已入账|已记账|确认入账|点按核对/.test(text))return fallback;
  let width=0;
  for(let i=0;i<text.length;i++){
    width+=text.charCodeAt(i)<128?1:2;
    if(width>limit)return fallback;
  }
  return text;
}

function amountLabel(receipt:Receipt):string {
  try{
    const minor=parseMoney(receipt.amount);
    const fx=receiptCurrency(receipt.raw);
    if(fx&&(fx.conflict||parseMoney(fx.value)!==minor))return '金额待核';
    const sign=receipt.direction==='INCOME'?'+':receipt.direction==='EXPENSE'?'−':'';
    // A bare numeric wallet line has no currency label. Never attach a
    // yuan symbol to unmarked money, an unresolved ¥/$ or a foreign quote.
    const code=fx?fx.code:'';
    const symbol=code==='CNY'?'¥':code;
    const value=(code==='JPY'||code==='KRW')&&minor%100===0?String(minor/100):moneyText(minor);
    if(fx&&!code)return '币种待核';
    const text=sign+symbol+value;
    // Never let SceneBoard crop a decimal, sign or currency code.
    return text.length>9||(code.length===3&&text.length>8)?'金额待核':text;
  }catch{return '金额待核';}
}

export function receiptBallSummary(receipt:Receipt,category:string,duplicate:boolean,showDetails:boolean):BallSummary {
  if(!showDetails)return {title:duplicate?'已有待核对':'账单待核对',content:'点按核对'};
  const amount=amountLabel(receipt);
  const leaf=category.split('/').pop()?.trim()||'';
  const label=shortLabel(leaf==='未分类'?'':leaf,8,'待分类');
  // A partial merchant or number can be misleading. Keep the full merchant
  // in the editor. An existing draft takes precedence over a new suggestion.
  if(!duplicate&&amount.includes('待核'))return {title:amount,content:'点按核对'};
  const caption=duplicate?'已有草稿':label;
  return {title:amount,content:caption+'·核对'};
}

// Keep the detailed reason in the app. Fit status feedback in the system's
// single caption line without implying a new payment or a successful post.
export function ballStatusCaption(message:string):string {
  if(message.startsWith('已有 5 笔'))return '请先核对5笔';
  if(message==='请先切到支付账单详情')return '请打开单笔详情';
  if(message==='已保存待核对，请返回归账')return '请回归账核对';
  if(message.includes('未完成')&&message!=='支付尚未完成')return '请回归账查看';
  return message.length<=7?message:'请回归账核对';
}
