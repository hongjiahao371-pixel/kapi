import {receiptCurrency} from './AmountTools';
import {parseMoney, moneyText} from './Ledger';
import {classify,field,productText,CategoryDecision} from './Categories';
export interface CaptureIdentity {direction:string;externalKey:string;evidenceKey?:string;}
export interface Receipt extends CaptureIdentity {amount:string;merchant:string;note:string;account:string;occurredAt:number;timeCandidate?:number;category:CategoryDecision;raw:string;warnings:string[];}
export function parseDate(text:string):number {
  const m=text.match(/(20\d{2})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})\s*日?\s*(\d{1,2})\s*[:：]\s*(\d{2})(?:\s*[:：]\s*(\d{2}))?/);
  if(!m)return 0;
  const d=new Date(Number(m[1]),Number(m[2])-1,Number(m[3]),Number(m[4]),Number(m[5]),Number(m[6]||'0'));
  if(d.getFullYear()!==Number(m[1])||d.getMonth()+1!==Number(m[2])||d.getDate()!==Number(m[3])||d.getHours()!==Number(m[4])||d.getMinutes()!==Number(m[5])||d.getSeconds()!==Number(m[6]||'0'))return 0;
  return d.getTime();
}
const PEER_REFUND_TITLE=/^(?:微信红包|转账)[-－—–]?退款$/;
export function returnedWechatOriginal(raw:string):boolean {
  const text=raw.replace(/[ \t\u3000]/g,'');
  return /^(?:转账[-－—–](?:转给|来自)|微信红包[-－—–](?:发给|来自|发出)|转账单号|红包单号|红包说明|微信转账)/m.test(text)&&
    /^(?:(?:当前|交易)状态[：:]?)?(?:(?:过期|超时|转账|红包)?已(?:退回|退还|退款|过期|失效)|已全额退款|退款成功)/m.test(text);
}

export function wechatRefundTitle(raw:string):boolean {
  return raw.split('\n').some((line:string)=>PEER_REFUND_TITLE.test(line.replace(/\s/g,'')));
}

// Only a separate credit receipt supplies its own payment identity. Do not let a
// returned transfer's original debit, refund record link or nearby IDs substitute.
export function wechatRefund(text:string):Receipt|undefined {
  if(text.length>4000)return undefined;
  const rows=text.split('\n').map((s:string)=>s.trim()).filter((s:string)=>!!s);
  const compact=rows.map((s:string)=>s.replace(/\s/g,''));
  const blocked=/按住说话|发送给朋友|转发给|选择聊天|聊天记录|全部会话|选择联系人|更多功能按钮|全部账单|账单列表|筛选交易|查找交易|收支统计|账单搜索|交易记录列表|微信聊天|聊天详情/;
  const otherPayment=/退款记录|退还|已退回|待付款|未到账|退款中|退款失败|退款处理中|交易单号|转账单号|红包单号|原订单号|支付单号|支付时间|转账时间|交易时间|付款方式|当前状态|支付成功|交易失败|待支付|交易关闭|已关闭|已取消/;
  if(compact.some((v:string)=>blocked.test(v)||otherPayment.test(v)))return undefined;
  const i=compact.findIndex((v:string)=>PEER_REFUND_TITLE.test(v));
  if(i<0||i>5||compact.filter((v:string)=>PEER_REFUND_TITLE.test(v)).length!==1)return undefined;
  const amount=(compact[i+1]||'').match(/^[+＋][¥￥]?(\d{1,9}(?:\.\d{1,2})?)元?$/);
  if(!amount||compact.filter((v:string)=>/^[+＋\-−－¥￥]|\d+\.\d{1,2}元?$/.test(v)).length!==1)return undefined;
  const fx=receiptCurrency(text);
  if(fx&&(fx.conflict||fx.code!=='CNY'))return undefined;
  let paid='';
  try{paid=moneyText(parseMoney(amount[1]));}catch{return undefined;}
  const status=compact.findIndex((v:string)=>v.startsWith('退款状态'));
  const time=compact.findIndex((v:string)=>v.startsWith('退款时间'));
  const method=compact.findIndex((v:string)=>v.startsWith('退款方式'));
  const number=compact.findIndex((v:string)=>v.startsWith('退款单号'));
  const original=compact.findIndex((v:string)=>/^(?:原订单|查看原订单)/.test(v));
  if(status!==i+2||time<=status||method<=time||number<=method||original<=number)return undefined;
  if(compact.filter((v:string)=>/^退款(?:状态|时间|方式|单号)/.test(v)).length!==4)return undefined;
  if(!/^退款状态[：:]?(?:已退款|退款成功|已退歉)$/.test(compact.slice(status,time).join('')))return undefined;
  const date=rows.slice(time,method).join(' ').replace(/^退\s*款\s*时\s*间\s*[：:]?\s*/,'');
  if(!/^20\d{2}\s*[-/.年]\s*\d{1,2}\s*[-/.月]\s*\d{1,2}\s*日?\s*\d{1,2}\s*[:：]\s*\d{2}(?:\s*[:：]\s*\d{2})?$/.test(date))return undefined;
  const occurredAt=parseDate(date);if(!occurredAt)return undefined;
  const account=compact.slice(method,number).join('').replace(/^退款方式[：:]?/,'');
  if(!account||account.length>100||!/银行|储蓄卡|信用卡|借记卡|零钱|钱包|通卡|原路退/.test(account)||/退款|时间|单号|订单|状态|未完成|失败/.test(account))return undefined;
  // Numeric blocks may wrap only immediately before the original-order link.
  const parts=rows.slice(number,original);
  parts[0]=parts[0].replace(/^退\s*款\s*单\s*号\s*[：:]?\s*/,'');
  if(!parts[0])parts.shift();
  if(parts.length<1||parts.length>2)return undefined;
  const blocks=parts[0].split(/\s+/);
  if(blocks.length>4||blocks.filter((s:string)=>s.length>=16).length>1)return undefined;
  let id=blocks.join('');
  if(parts.length===2){
    if(id.length<12||!/^\d{1,11}$/.test(parts[1]))return undefined;
    id+=parts[1];
  }
  if(!/^\d{16,64}$/.test(id)||/^0+$/.test(id)||
    !/^(?:原订单[：:]?)?查看原订单[>›〉]?$/.test(compact.slice(original,original+(compact[original]==='原订单'?2:1)).join('')))return undefined;
  if(compact.slice(original+1).some((v:string)=>/^\d+$|状态|单号|成功|退款|支付时间|已取消|已关闭/.test(v)))return undefined;
  const merchant=compact[i].startsWith('微信红包')?'微信红包退款':'微信转账退款';
  return {amount:paid,direction:'INCOME',merchant:merchant,note:'',account:account,occurredAt:occurredAt,externalKey:'WECHAT:'+id,
    category:classify(merchant,'',text,'INCOME'),raw:text,warnings:[]};
}

export function parseReceipt(raw:string):Receipt {
  const text=raw.replace(/[０-９]/g,(v:string)=>String.fromCharCode(v.charCodeAt(0)-0xFEE0))
    .replace(/[−－﹣]/g,'-').replace(/(\d)[．。](?=\d)/g,'$1.').replace(/\r/g,'')
    // Limit the OCR correction to seconds in a dated clock, never decimal amounts.
    .replace(/(20\d{2}[ \t]*[-/.年][ \t]*\d{1,2}[ \t]*[-/.月][ \t]*\d{1,2}[ \t]*日?[ \t]*\d{1,2}[ \t]*[:：][ \t]*\d{2})[ \t]*\.[ \t]*(\d{2})(?![\d.])/g,'$1:$2');
  const lines=text.split('\n').map((v:string)=>v.trim()).filter((v:string)=>!!v);
  const returned=returnedWechatOriginal(text);
  if(returned||wechatRefundTitle(text)){
    const refund=returned?undefined:wechatRefund(text);
    if(refund)return refund;
    const warning=returned?'原单已退还，请打开退款详情':'退款凭据不完整，请核对退款详情';
    return {amount:'',direction:'INCOME',merchant:'',note:'',account:'',occurredAt:0,externalKey:'',
      category:{path:'',reason:warning,candidates:[],needsReview:true},raw:text,warnings:[warning]};
  }
  const amounts:string[]=[];
  const paidAmount=/^(?:[¥￥]\s*)?([+＋-]?)\s*(?:[¥￥]\s*)?((?:\d{1,3}(?:[,，]\d{3})+|\d{1,9})\s*\.\s*\d{1,2})(?:\s*元)?$/;
  // An order total and discount can each occupy their own visual line in OCR.
  // Only suppress a standalone price if a separate label identifies the breakdown.
  const detailValue=/^(?:订单金额|订单原价|原价|商品总价|优惠金额|手续费|立减|优惠券|.{1,10}立减|.{1,10}优惠)[：:]?$/;
  let positive=false,negative=false;
  let headerIndex=-1;
  let invalidAmount=false;

  lines.forEach((line:string,index:number)=>{
    const m=line.match(paidAmount);
    if(!m||detailValue.test((lines[index-1]||'').trim()))return;
    if(headerIndex<0)headerIndex=index;
    if(m[1]==='+'||m[1]==='＋')positive=true;
    if(m[1]==='-')negative=true;
    try{const value=moneyText(parseMoney(m[2].replace(/[\s,，]/g,'')));if(!amounts.includes(value))amounts.push(value);}catch{invalidAmount=true;}
  });
  // Parse the complete field, including a wrapped value. A positive order total
  // must never rescue a zero/malformed actual payment or a second payment.
  const explicit:string[]=[];
  lines.forEach((line:string,index:number)=>{
    const label=line.match(/^(?:实付款|实付金额|实际支付|付款金额|支付金额|交易金额)[：:\s]*(.*)$/);
    if(!label)return;
    const value=(label[1]||lines[index+1]||'').trim();
    const m=value.match(/^(?:[¥￥]\s*)?([+＋-]?)\s*(?:[¥￥]\s*)?((?:\d{1,3}(?:[,，]\d{3})+|\d{1,9})(?:\s*\.\s*\d{1,2})?)(?:\s*元)?$/);
    if(!m){
      // Foreign amounts are resolved by the currency-aware review path.
      if(/^[+＋¥￥\d-]/.test(value)&&!receiptCurrency(value))invalidAmount=true;
      return;
    }
    if(m[1]==='+'||m[1]==='＋')positive=true;
    if(m[1]==='-')negative=true;
    try{
      const paid=moneyText(parseMoney(m[2].replace(/[\s,，]/g,'')));
      if(!explicit.includes(paid))explicit.push(paid);
    }catch{invalidAmount=true;}
  });
  if(explicit.length)amounts.splice(0,amounts.length,...explicit);
  if(invalidAmount)amounts.length=0;
  const fx=receiptCurrency(text);
  // Reuse the platform's existing merchant and review rules. A foreign amount
  // is only a candidate. The editor will require a confirmed CNY value.
  const merchantLines=lines.slice();
  if(headerIndex>=0)merchantLines[headerIndex]=merchantLines[headerIndex].replace(/[+＋,，]/g,'');
  if(!invalidAmount&&fx&&fx.row>=0&&fx.value&&amounts.length===0&&!detailValue.test(lines[fx.row-1]||'')){
    try{const parsed=moneyText(parseMoney(fx.value));amounts.push(parsed);merchantLines[fx.row]=parsed;}catch{}
  }
  const merchant=receiptMerchant(merchantLines);
  // Payment time outranks order/create timestamps further down the screenshot.
  let occurredAt=0;
  const refunded=lines.some((s:string)=>/^(?:(?:当前|交易)状态[：:\s]*)?退款(?:成功|到账)$/.test(s));
  const timeLabels=['支付时间','付款时间','交易时间','转账时间','到账时间','收款时间','扣款时间'];
  if(refunded)timeLabels.unshift('退款时间');
  for(const label of timeLabels){
    for(let i=0;i<lines.length;i++)if(lines[i].startsWith(label)){
      occurredAt=parseDate(lines[i].slice(label.length))||parseDate(lines[i+1]||'')||
        parseDate((lines[i+1]||'')+' '+(lines[i+2]||''))||parseDate(lines[i-1]||'');if(occurredAt)break;
    }
    if(occurredAt)break;
  }
  const created=text.match(/(?:订单|交易)?创建时间[：:\s]*(20\d{2}[-/.年]\s*\d{1,2}[-/.月]\s*\d{1,2}日?\s+\d{1,2}[:：]\d{2}[:：]\d{2})/);
  const candidate=(!occurredAt&&created&&lines.some((v:string)=>v==='账单详情')&&
    lines.some((v:string)=>v==='交易成功')&&lines.some((v:string)=>v.startsWith('付款方式'))&&
    !timeLabels.some((label:string)=>lines.some((v:string)=>v.startsWith(label))))?parseDate(created[1]):0;
  const direction=positive||refunded||lines.some((v:string)=>/^(?:(?:当前|交易)状态[：:\s]*)?收款成功$/.test(v))||lines.some((s:string)=>/^(?:收支类型|交易类型)?[：:\s]*收入$/.test(s))?'INCOME':'EXPENSE';
  const note=productText(lines);
  // Read labels and wallet-owned chrome, not words in a product or counterparty.
  const fields=lines.map((line:string)=>line.replace(/\s/g,''));
  const wechat=fields.some((line:string)=>/^(?:本服务由财付通提供|收单机构[：:]?财付通支付|支付方式[：:]?零钱|微信支付$|零钱(?:通)?$)/.test(line))||
    (fields.some((line:string)=>line.startsWith('当前状态'))&&fields.some((line:string)=>line.startsWith('支付方式'))&&
     fields.some((line:string)=>line.startsWith('交易单号'))&&fields.some((line:string)=>/^(?:商户单号|收单机构|账单服务)/.test(line)));
  const alipay=fields.some((line:string)=>/^(?:支付宝(?:账单|支付)?$|付款方式[：:]?(?:余额宝|花呗|支付宝余额)|支付宝交易号|支付宝会员)/.test(line));
  let key='';
  for(const label of ['交易单号','交易号','支付单号']){
    for(let i=0;i<lines.length;i++)if(lines[i].startsWith(label)){
      let value=lines[i].slice(label.length).replace(/[：:\s]/g,'');
      const next=i+(value?1:2);
      if(!value)value=(lines[i+1]||'').replace(/\s/g,'');
      if(/^[0-9A-Za-z]{16,64}$/.test(value)){
        if(/^\d{1,12}$/.test(lines[next]||'') && value.length<32)value+=lines[next];
        if(wechat&&alipay)break;
        if(wechat)key='WECHAT:'+value;
        else if(alipay||label==='交易号'||lines.some((line:string)=>line.startsWith('付款方式')))key='ALIPAY:'+value;
        break;
      }
    }if(key)break;
  }
  const warnings:string[]=[];
  if(wechat&&alipay)warnings.push('支付渠道冲突，请核对交易凭据');
  if(positive&&negative)warnings.push('收支方向冲突，请核对');
  if(fx?.conflict)warnings.push('币种或原币金额存在冲突，请手动核对');
  if(amounts.length!==1)warnings.push(amounts.length?'存在多个金额，请手动核对':'未读取到金额，请手动填写');
  if(!occurredAt&&!candidate)warnings.push('未读取到交易时间，请手动填写');
  if(!merchant)warnings.push('未读取到商户，请手动填写');
  const method=direction==='INCOME'?(field(lines,'到账方式')||field(lines,'收款方式')||field(lines,'退款方式')):(field(lines,'付款方式')||field(lines,'支付方式'));
  const paymentAccount=/^(?:(?:交易|支付|订单|商户|流水)(?:编号|号|单号)|付款方式|支付时间|创建时间|商品描述|商户全称|收款方全称|订单金额|账单分类|交易详情|交易成功|自动扣款成功|等待确认收货|20\d\d[-/.年]|\d{10,})/.test(method)?'':method;
  const receipt:Receipt={amount:amounts.length===1?amounts[0]:'',direction:direction,merchant:merchant,note:note,account:paymentAccount.replace(/\s*查看扣款顺序.*$/,'').trim(),occurredAt:occurredAt,externalKey:key,category:classify(merchant,note,text,direction),raw:text,warnings:warnings};
  if(candidate)receipt.timeCandidate=candidate;
  return receipt;
}
const CATALOG_LABELS=['当前状态','支付时间','商品','商户全称','收单机构','支付方式','交易单号','商户单号','收款方全称','付款方式'];

// A receipt heading may be a row of tabs, a button, or a short store name.
// Keep a recognisable storefront ahead of the legal settlement entity.
function merchantCandidate(line:string):string {
  const v=line.replace(/(?:\s*联系商家)?\s*[>›»]*$/,'').trim();
  const compact=v.replace(/[\s|·丨○ⓥ>›]/g,'');
  if(!v||v.length>=100||!/[a-zA-Z\u3400-\u9fff]/.test(v))return '';
  if(/^(?:服务|会员|主页|首页|小程序|账单详情|转账详情|订单详情|全部账单|联系商家|账单列表|支付详情|扫码付款|微信支付|支付宝|交易详.{0,2}情)$/.test(compact))return '';
  if(/^(?:服务|主页|会员|首页|小程序).{0,14}(?:交易|详情)/.test(compact)||/^(?:服务|会员|主页|首页|小程序){2,}$/.test(compact))return '';
  if(/^(?:当前状态|交易状态|订单状态|交易成功|交易完成|支付成功|支付完成|收款成功|转账成功|付款成功|退款成功|实付金额|支付金额|付款金额|交易金额|支付中|交易关闭|支付失败)/.test(compact))return '';
  if(/^(?:自动扣款成功|自动续费|等待确认收货|管理自动续费|详情|订单金额|交易详情|账户余额|可得积分|查看详情|收起|展开|更多|交易关闭|单击识别账单|归账|正在本机识别|还款成功|创建时间|账单分类)/.test(compact)||/^\d{1,2}[:：]\d{2}/.test(compact))return '';
  if(CATALOG_LABELS.some((label:string)=>v===label||v.startsWith(label+' ')||v.startsWith(label+'：')||v.startsWith(label+':')))return '';
  // A lone closing bracket is common in small shop headings. Never invent
  // a branch delimiter or change a paired name for presentation.
  return /^[^()（）]+[）)]$/.test(v)?v.slice(0,-1).trim():v;
}
function merchantKey(s:string):string {
  return s.replace(/\s/g,'').replace(/（/g,'(').replace(/）/g,')');
}
function receiptMerchant(lines:string[]):string {
  const pos=lines.findIndex((s:string)=>/^(?:[¥￥]\s*)?-?\s*\d{1,9}\s*\.\s*\d{1,2}(?:\s*元)?$/.test(s));
  const above=pos>0?merchantCandidate(lines[pos-1]):'';
  const named=merchantCandidate(field(lines,'商户名称'));
  if(named)return named;
  if(above){
    // Brand and legal payee often differ. Repair only one missing glyph in a
    // corporate heading corroborated by two independently labelled fields.
    const full=merchantCandidate(field(lines,'收款方全称')||field(lines,'商户全称'));
    const compact=merchantKey(above),legal=merchantKey(full);
    if(compact.length>=6&&compact.endsWith('公司')&&legal.endsWith('公司')&&legal.length===compact.length+1&&
      lines.some((line:string)=>/^(?:管理自动续费|自动扣款服务|签约商户|扣款商户|商户服务|商品说明)/.test(line)&&merchantKey(line).includes(legal))){
      for(let i=0;i<legal.length;i++)if(legal.slice(0,i)+legal.slice(i+1)===compact)return full;
    }
    return above;
  }
  // Only trust a single value bounded by the amount and a status row.
  if(pos>=0&&pos+2<lines.length&&/^(?:(?:当前|交易)状态|(?:支付|交易|付款|转账|收款|退款)(?:成功|完成|到账)$)/.test(lines[pos+2])){
    const below=merchantCandidate(lines[pos+1]);
    if(below)return below;
  }
  for(const label of ['收款方全称','商户全称','收款方']){
    const candidate=merchantCandidate(field(lines,label));
    if(candidate)return candidate;
  }
  return '';
}

// Image identity survives all review edits. A payment transaction number remains authoritative.
export function attachScreenshotIdentity(receipt:Receipt,sha256:string):Receipt {
  if(!/^[0-9a-f]{64}$/i.test(sha256))throw new Error('截图指纹无效，请重新选择');
  if(!receipt.externalKey)receipt.externalKey='SCREENSHOT:'+sha256.toLowerCase();
  return receipt;
}
