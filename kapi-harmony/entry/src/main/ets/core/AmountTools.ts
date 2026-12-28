// Keep intermediates rational. Only the final positive ledger amount is rounded to fen.
class Ratio {
  n:bigint;
  d:bigint;
  constructor(n:bigint,d:bigint=BigInt(1)){
    if(d===BigInt(0))throw new Error('不能除以零');
    this.n=d<BigInt(0)?-n:n;this.d=d<BigInt(0)?-d:d;
    if(this.n.toString().length>420||this.d.toString().length>420)throw new Error('请简化算式');
  }
  static value(text:string):Ratio {
    const parts=text.split('.'),tail=parts[1]||'';
    return new Ratio(BigInt((parts[0]||'0')+tail),BigInt('1'+'0'.repeat(tail.length)));
  }
  apply(op:string,b:Ratio):Ratio {
    if(op==='*')return new Ratio(this.n*b.n,this.d*b.d);
    if(op==='/')return new Ratio(this.n*b.d,this.d*b.n);
    return new Ratio(this.n*b.d+(op==='+'?b.n:-b.n)*this.d,this.d*b.d);
  }
  scaled(places:number):string {
    if(this.n<BigInt(0))throw new Error('金额不能为负');
    const scaled=this.n*BigInt('1'+'0'.repeat(places));
    return ((scaled*BigInt(2)+this.d)/(this.d*BigInt(2))).toString();
  }
}
class Expression {
  private text:string;
  private i:number=0;
  constructor(text:string){this.text=text;}
  parse():string {
    const result=this.sum(0);
    if(this.i!==this.text.length)throw new Error('请检查运算符和括号');
    if(result.n*BigInt(100)>result.d*BigInt('99999999999'))throw new Error('金额超出范围');
    const digits=result.scaled(2).padStart(3,'0');return digits.slice(0,-2)+'.'+digits.slice(-2);
  }
  private sum(depth:number):Ratio {
    let a=this.product(depth);
    while(this.text[this.i]==='+'||this.text[this.i]==='-')a=a.apply(this.text[this.i++],this.product(depth));
    return a;
  }
  private product(depth:number):Ratio {
    let a=this.factor(depth);
    while(this.text[this.i]==='*'||this.text[this.i]==='/')a=a.apply(this.text[this.i++],this.factor(depth));
    return a;
  }
  private factor(depth:number):Ratio {
    if(depth>16)throw new Error('算式嵌套过深');
    const c=this.text[this.i];let a:Ratio;
    if(c==='('){
      this.i++;a=this.sum(depth+1);
      if(this.text[this.i++]!==')')throw new Error('请补全括号');
    }else if(c==='+'||c==='-'){
      this.i++;a=new Ratio(BigInt(0)).apply(c,this.factor(depth+1));
    }else{
      const match=this.text.slice(this.i).match(/^(?:\d{1,12}(?:\.\d{0,8})?|\.\d{1,8})/);
      if(!match)throw new Error('请输入完整算式');
      this.i+=match[0].length;a=Ratio.value(match[0]);
    }
    if(this.text[this.i]==='%'){this.i++;a=a.apply('/',Ratio.value('100'));}
    return a;
  }
}
export function calculateAmount(raw:string):string {
  if(raw.length>160)throw new Error('算式过长');
  return new Expression(raw.replace(/×/g,'*').replace(/÷/g,'/').replace(/−/g,'-').replace(/\s/g,'')).parse();
}

export const FX_CODES:string[]=['CNY','USD','HKD','EUR','GBP','JPY','KRW','AUD','CAD','SGD','THB','TWD','MOP'];
export const FX_NAMES:string[]=['人民币','美元','港币','欧元','英镑','日元','韩元','澳元','加元','新加坡元','泰铢','新台币','澳门元'];
export interface CurrencyConversion {
  currency:string;originalAmount:string;rateToCny:string;baseAmountMinor:number;rateDate:string;source:string;kind:string;
}
function validDate(day:string):number {
  if(typeof day!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(day))throw new Error('请核对交易日期');
  const d=new Date(day+'T00:00:00Z');
  if(!Number.isFinite(d.getTime())||d.toISOString().slice(0,10)!==day)throw new Error('请核对交易日期');
  return d.getTime();
}
function checkedAmount(code:string,value:string):Ratio {
  if(!FX_CODES.includes(code))throw new Error('请选择币种');
  if(typeof value!=='string'||!/^\d{1,12}(?:\.\d{1,2})?$/.test(value)||Number(value)<=0)throw new Error('请核对原币金额');
  if((code==='JPY'||code==='KRW')&&value.includes('.')&&!/\.0+$/.test(value))throw new Error('日元和韩元需填写整数');
  return Ratio.value(value);
}
function checkedRate(rate:string):Ratio {
  if(typeof rate!=='string'||!/^\d{1,6}(?:\.\d{1,12})?$/.test(rate)||Number(rate)<=0)throw new Error('请输入正汇率，最多 12 位小数');
  return Ratio.value(rate);
}
function validate(f:CurrencyConversion,minor:number):CurrencyConversion {
  if(!Number.isSafeInteger(minor)||minor<=0||minor>99999999999||f.baseAmountMinor!==minor)throw new Error('金额已变化或超出范围，请重新核对币种与折合金额');
  validDate(f.rateDate);
  const original=checkedAmount(f.currency,f.originalAmount),rate=checkedRate(f.rateToCny);
  if(!['IDENTIFIED','REFERENCE','SETTLED'].includes(f.kind)||typeof f.source!=='string'||!f.source.trim()||f.source.length>100)throw new Error('请核对汇率来源');
  if((f.currency==='CNY')!==(f.kind==='IDENTIFIED')||(f.kind==='IDENTIFIED'&&rate.n!==rate.d))throw new Error('币种确认信息无效');
  if(f.kind!=='SETTLED'&&Number(original.apply('*',rate).scaled(2))!==minor)throw new Error('请核对汇率与折合金额');
  return f;
}
export function parseConversion(text:string,minor:number):CurrencyConversion {
  if(typeof text!=='string'||!text||text.length>4096)throw new Error('外币记录格式错误');
  const f=JSON.parse(text) as CurrencyConversion;
  if(f.kind===undefined)f.kind='REFERENCE';
  return validate(f,minor);
}
export function convertAmount(code:string,value:string,rate:string,day:string,settledMinor:number=0,source:string='手动汇率'):CurrencyConversion {
  const original=checkedAmount(code,value);
  if(code==='CNY')rate='1';
  const settled=code!=='CNY'&&settledMinor!==0;
  if(settled){
    if(!Number.isSafeInteger(settledMinor)||settledMinor<=0)throw new Error('请填写实际扣款');
    const digits=new Ratio(BigInt(settledMinor),BigInt(100)).apply('/',original).scaled(12).padStart(13,'0');
    rate=(digits.slice(0,-12)+'.'+digits.slice(-12)).replace(/0+$/,'').replace(/\.$/,'');
  }
  const base=settled?settledMinor:Number(original.apply('*',checkedRate(rate)).scaled(2));
  return validate({currency:code,originalAmount:value,baseAmountMinor:base,rateDate:day,rateToCny:rate,source:code==='CNY'?'用户确认人民币':settled?'用户核对实付':source,kind:code==='CNY'?'IDENTIFIED':settled?'SETTLED':'REFERENCE'},base);
}
export function conversionLabel(text:string,minor:number):string {
  try{const f=parseConversion(text,minor);return f.currency+' '+f.originalAmount+' · '+f.source+' · '+f.rateDate;}
  catch{return '请重新核对外币信息';}
}
export interface RateQuote {base:string;quote:string;date:string;rate:number;}
export function rateURL(code:string,day:string):string {
  if(!FX_CODES.includes(code)||code==='CNY')throw new Error('请选择外币');
  const now=new Date();if(validDate(day)>Date.UTC(now.getFullYear(),now.getMonth(),now.getDate()))throw new Error('未来日期请手动核对汇率');
  return 'https://api.frankfurter.dev/v2/rate/'+code.toLowerCase()+'/cny?date='+day;
}
export function readRate(text:string,code:string,day:string):RateQuote {
  if(text.length>4096)throw new Error('汇率数据过长');
  const q=JSON.parse(text) as RateQuote;
  const age=validDate(day)-validDate(q.date);
  if(q.base.toUpperCase()!==code||q.quote.toUpperCase()!=='CNY'||age<0||age>864000000||typeof q.rate!=='number')throw new Error('汇率币种或日期不符');
  checkedRate(String(q.rate));return q;
}

const SYMBOLS:Record<string,string>={
  'US$':'USD','HK$':'HKD','AU$':'AUD','A$':'AUD','C$':'CAD','CA$':'CAD','S$':'SGD','SG$':'SGD',
  'NT$':'TWD','TW$':'TWD','MOP$':'MOP','MO$':'MOP','JP¥':'JPY','CN¥':'CNY','円':'JPY','YEN':'JPY',
  'RMB':'CNY','NTD':'TWD','美金':'USD','日圆':'JPY','日圓':'JPY','新臺幣':'TWD','港元':'HKD','港幣':'HKD',
  '澳門元':'MOP','歐元':'EUR','英鎊':'GBP','韓元':'KRW','泰銖':'THB','台币':'TWD','臺幣':'TWD','新币':'SGD','新元':'SGD',
  '₩':'KRW','￦':'KRW','฿':'THB','€':'EUR','£':'GBP','¥':'YEN_OR_YUAN','$':'DOLLAR'
};
export interface ReceiptCurrency {code:string;value:string;conflict:boolean;row:number;}
function currencyCode(raw:string):string {
  const name=FX_NAMES.indexOf(raw);
  return name>=0?FX_CODES[name]:FX_CODES.includes(raw)?raw:(Object.keys(SYMBOLS).includes(raw)?SYMBOLS[raw]:'');
}
function possibleCodes(token:string):string[]{
  const c=currencyCode(token);
  if(c==='YEN_OR_YUAN')return ['CNY','JPY'];
  if(c==='DOLLAR')return ['USD','HKD','AUD','CAD','SGD','TWD','MOP'];
  return c&&FX_CODES.includes(c)?[c]:[];
}
// Do not infer a currency from a place, merchant, product description or reference exchange rate.
export function receiptCurrency(raw:string):ReceiptCurrency|undefined {
  const lines=raw.slice(0,12000).toUpperCase().replace(/[￥]/g,'¥').replace(/＄/g,'$').split('\n').map((line:string)=>line.replace(/\s/g,'')).filter((s:string)=>!!s);
  const context:string[]=[];
  const label=/^(?:支付币种|交易币种|结算币种|币种|CURRENCY)[：:]?(.*)$/;
  for(let i=0;i<lines.length;i++){
    const m=lines[i].match(label);
    if(m)context.push(m[1]||lines[i+1]||'?');
  }
  const amounts:ReceiptCurrency[]=[];
  for(let i=0;i<lines.length;i++){
    const s=lines[i].replace(/^(?:实付款|实际支付|实付金额|交易金额|支付金额|付款金额|收款金额|到账金额|退款金额|实付|金额|支出|收入|PAID)[：:]?/,'');
    const m=s.match(/^[+\-−]?([^0-9+\-−]{0,10})[+\-−]?((?:\d{1,3}(?:,\d{3})+|\d{1,12})(?:\.\d{1,2})?)([^0-9]{0,10})$/);
    if(!m)continue;
    const tokens=context.slice();
    let skip=false;
    for(const part of [m[1],m[3]]){
      if(!part||part==='元')continue;
      if(currencyCode(part))tokens.push(part);
      else if(part.length>1&&currencyCode(part.slice(0,-1))&&currencyCode(part.slice(-1)))tokens.push(part.slice(0,-1),part.slice(-1));
      else if(/^[A-Z]{3}$/.test(part)&&!['APP','VIP'].includes(part))tokens.push('?');
      else skip=true;
    }
    if(skip)continue;
    if(!tokens.length){
      for(const nearby of [lines[i-1],lines[i+1]])if(nearby&&currencyCode(nearby))tokens.push(nearby);
    }
    if(!tokens.length)continue;
    const value=m[2].replace(/,/g,'');if(Number(value)<=0)continue;
    let codes=FX_CODES.slice();
    for(const token of tokens){const options=possibleCodes(token);codes=codes.filter((c:string)=>options.includes(c));}
    if(codes.includes('CNY')&&codes.includes('JPY')&&!Number.isInteger(Number(value)))codes=['CNY'];
    const code=codes.length===1?codes[0]:'';
    amounts.push({code:code,value:value,row:i,conflict:!codes.length});
  }
  if(amounts.length===0)return context.length&&context.some((t:string)=>currencyCode(t)!=='CNY')?{code:'',value:'',row:-1,conflict:true}:undefined;
  const first=amounts[0];
  if(amounts.some((a:ReceiptCurrency)=>a.code!==first.code||a.conflict||Number(a.value)!==Number(first.value))){
    // Preserve existing CNY amount resolution, including actual payments with discounts.
    if(amounts.every((a:ReceiptCurrency)=>a.code==='CNY'))return undefined;
    return {code:'',value:'',row:-1,conflict:true};
  }
  return first;
}
