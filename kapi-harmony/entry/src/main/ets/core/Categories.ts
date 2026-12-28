import { CATALOG, CategoryRule } from './CategoryCatalog';
const FIELD_STOP_LABELS=CATALOG.labels.concat(['交易详情','商品详情','订单详情','账单管理','订单完成']);
export interface CategoryDecision {path:string;reason:string;candidates:string[];needsReview:boolean;personalCode?:boolean;}
function path(r:CategoryRule):string { return r.major+(r.minor?'/'+r.minor:''); }
function has(text:string,key:string):boolean {
  if (!text.toLowerCase().includes(key.toLowerCase())) return false;
  if (/^[\x00-\x7f]*$/.test(key) && /[a-z0-9]/i.test(key)) {
    const escaped=key.replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
    return new RegExp('(^|[^a-z0-9])'+escaped+'([^a-z0-9]|$)','i').test(text);
  }
  return true;
}
function first(text:string,rules:CategoryRule[]):string {const r=rules.find((r:CategoryRule)=>r.keywords.some((k:string)=>has(text,k)));return r?path(r):'';}
function useful(v:string):boolean {return !!v && !FIELD_STOP_LABELS.some((label:string)=>v===label||v.startsWith(label+' ')||v.startsWith(label+':')||v.startsWith(label+'：')) && !CATALOG.chrome.includes(v) && !/https?:\/\/|O1CN|_!!|^共\d+件$/.test(v) && !(v.length<=24&&/\d{4}[-/.年]\d{1,2}[-/.月]\d{1,2}/.test(v));}
export function field(lines:string[],label:string):string {
  let before=false;
  for (let i=0;i<lines.length;i++) {
    if (['支付时间','创建时间','转账时间'].includes(lines[i])) {
      if (i>0 && /^\d{4}[-/.年]/.test(lines[i-1])) before=true;
      if (i+1<lines.length && /^\d{4}[-/.年]/.test(lines[i+1])) before=false;
      break;
    }
  }
  for (let i=0;i<lines.length;i++) {
    for (const sep of [' ',':','：']) {
      if (lines[i].startsWith(label+sep)) {const v=lines[i].slice(label.length+1).trim();if (useful(v))return v;}
    }
    if (lines[i]===label) {
      for (const step of (before?[-1,1]:[1,-1])) {const v=lines[i+step]||'';if(useful(v))return v;}
    }
  }
  return '';
}
export function productText(lines:string[]):string {
  for (const label of ['商品说明','红包说明','商品','缴费说明']) {
    const v=field(lines,label).replace(/^\d{4}\s*[-/.年]\s*\d{1,2}\s*[-/.月]\s*\d{1,2}\s*日?\s+\d{1,2}[:：]\d{2}(?:[:：]\d{2})?\s*/,'');
    if(useful(v))return v;
  }
  for (let i=0;i<lines.length;i++) {
    if (lines.includes('交易详情') && /\s+共\d+件$/.test(lines[i])) return lines[i].replace(/\s+共\d+件$/,'');
    if (/^共\d+件$/.test(lines[i])) {
      for (const step of [-1,1]) {const v=(lines[i+step]||'').replace(/^\d{4}\s*[-/.年]\s*\d{1,2}\s*[-/.月]\s*\d{1,2}\s*日?\s+\d{1,2}[:：]\d{2}(?:[:：]\d{2})?\s*/,'');if(useful(v))return v;}
    }
  }
  return '';
}
export function categoryPaths(direction:string):string[] {
  const result:string[]=[];
  (direction==='INCOME'?CATALOG.income:CATALOG.expense).forEach((r:CategoryRule)=>{if(!result.includes(path(r)))result.push(path(r));});
  return result;
}
function product(text:string):string {
  if (['泡泡玛特','POPMART','POP MART','LABUBU','收藏公仔','手办'].some((k:string)=>has(text,k)))return '娱乐/潮玩';
  const result=first(text,CATALOG.product.concat(CATALOG.expense).filter((r:CategoryRule)=>!r.merchantOnly&&!r.rawOnly));
  if(result==='购物/服饰' && ['儿童','宝宝','婴儿','童装','童鞋'].some((k:string)=>text.includes(k)))return '育儿';
  return result;
}
/** A store's display name can omit its trade. A register reference by itself
 * never classifies the purchase or changes its displayed merchant. */
function registerCategory(shop:string,goods:string,lines:string[]):string {
  if(!/店[）)]?$/.test(shop)||shop.length<3||/平台|代收|支付公司|有限公司/.test(shop))return '';
  if(!/^(?:(?:美团|银联|支付宝|微信)?收银(?:台)?(?:收款)?|门店收款|收钱码收款|扫码收款|付款码支付)(?:[0-9]{6,32})?$/.test(goods.replace(/\s/g,'')))return '';
  if(!lines.some((s:string)=>/^(?:当前状态[ ：:]*)?(?:支付|交易)成功$/.test(s)))return '';
  if(lines.filter((s:string)=>/^(?:收款方全称|商户全称)/.test(s)).length!==1)return '';
  const payee=(field(lines,'收款方全称')||field(lines,'商户全称')).replace(/\s/g,'');
  const match=payee.match(/^.{2,40}?(餐饮店|餐饮服务店|小吃店|饭馆|面馆|水果店|便利店|超市|药房|药店)(?:[（(]个体工商户[)）])?$/);
  if(!match||/公司|平台|代收|支付|聚合|转账|商贸|结算/.test(payee))return '';
  const trade=match[1];
  const result=trade==='水果店'?'餐饮/水果':trade==='便利店'||trade==='超市'?'日用/'+trade:
    trade==='药房'||trade==='药店'?'医疗/药品':'餐饮';
  const wallet=field(lines,'账单分类');
  if(wallet&&!wallet.startsWith(result.split('/')[0]))return '';
  return result;
}
// A personal code can display a nickname that looks exactly like a shop.
// These patterns only constrain classification, never validate a receipt.
function peerHeading(text:string):boolean {
  return /扫(?:二维)?码付款[-－—–:：]?给/.test(text.replace(/[\s\u200b]/g,''))||
    /^\s*给[^\n]+\n扫\s*(?:二\s*维\s*)?码\s*付\s*款\s*[-－—–:：]?\s*$/m.test(text);
}
function codeCategory(lines:string[]):string {
  if(lines.filter((line:string)=>/^账单分类(?:[ :：]|$)/.test(line)).length!==1)return '';
  const value=field(lines,'账单分类').replace(/[>›〉\s]+$/,'');
  if(value==='餐饮美食')return '餐饮';
  if(value==='日用百货')return '日用';
  if(value==='数码电器')return '购物/数码';
  return '';
}
function codeDecision(path:string):CategoryDecision {
  return {path:path,reason:path?'依据钱包标注的账单分类':'个人扫码对象可能重名，请核对用途',
    candidates:path?[path]:[],needsReview:!path,personalCode:true};
}
const PLATE_AND_LOCATION=/^(?:车牌(?:号)?[：: ]*)?[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼][A-Z][·.]?[A-Z0-9]{5,6}(?:\s*[-－—–:：·]\s*|\s+)\S.{0,96}$/i;
function contextualProduct(merchant:string,goods:string):string {
  if(merchant.includes('腾讯')&&/^(?:[0-9]+个)?微信豆(?:\s*[*×x]\s*[0-9]+)?$/.test(goods))return '其他/软件服务';
  if(/停车|泊车|车库|车场/.test(merchant)&&PLATE_AND_LOCATION.test(goods))return '交通/停车';
  const item=product(goods);
  if(item)return item;
  if(/餐饮|饮品|茶饮|饮料|甜品|茶店/.test(merchant)&&
    /(?:^|[:：·])(?:手打|鲜榨|招牌)?(?:柠檬茶|果茶|杨枝甘露|奶盖茶|果汁|拿铁)(?:[（(]|$)/.test(goods))return '餐饮/咖啡茶饮';
  return '';
}
export function classify(merchant:string,note:string,raw:string,direction:string):CategoryDecision {
  const text=(raw||'商品：'+note).replace(/为您推荐[\s\S]*?(?=计入收支|开关|备注|账单分类|交易详情|商品说明|商品|支付时间|付款方式|$)/g,'').replace(/^\s*商家小程序.*$/gm,'');
  const lines=text.split(/\n/).map((s:string)=>s.trim()).filter((s:string)=>!!s);
  const rules=direction==='INCOME'?CATALOG.income:CATALOG.expense;
  const plain=rules.filter((r:CategoryRule)=>!r.merchantOnly&&!r.rawOnly);
  let result='';let reason='信息不足，请选择分类';let candidates:string[]=[];
  if (direction==='INCOME' && /退款成功|退款到账|退款方式/.test(text))return {path:'退款',reason:'退款状态',candidates:['退款'],needsReview:false};
  if(peerHeading(text))return codeDecision('');
  if (/对方账户|转给/.test(text))return {path:'',reason:'个人转账或扫码对象不足以判断用途',candidates:[],needsReview:true};
  const collection=/收[钱线款]码收款|扫收[钱款]码付款/.test(text);
  if(collection&&direction==='INCOME'&&text.includes('收款方式'))return codeDecision('');
  if(collection&&/[（(]\s*个人\s*[)）]/.test(merchant+'\n'+text))return codeDecision(direction==='EXPENSE'?codeCategory(lines):'');
  const m=/没读到商户|加载中|正在加载|加载失败|未知商户/.test(merchant)?'':merchant.trim();
  const packet=field(lines,'红包说明');
  if(packet.includes('红包'))result=direction==='INCOME'?'红包':'人情/红包';
  const goods=productText(lines)||(raw&&useful(note)?note:'');
  if(!result&&goods){
    if(direction==='EXPENSE'&&/必火推广|广告投放|推广服务|广告推广|推广费|流量推广/.test(goods)){
      return {path:'',reason:'推广服务不能据商户推断用途，请核对',candidates:[],needsReview:true};
    }
    const items=goods.split(/[、；;]|\s+\+\s+/).map((s:string)=>s.trim()).filter((s:string)=>!!s);
    const paths=items.map((s:string)=>direction==='INCOME'?first(s,plain):items.length===1?contextualProduct(m,s):product(s));
    candidates=paths.filter((s:string,i:number)=>!!s&&paths.indexOf(s)===i);
    if(items.length>1){
      const majors=paths.map((s:string)=>s.split('/')[0]);
      if(paths.every((s:string)=>!!s)&&majors.every((s:string)=>s===majors[0]))result=paths.every((s:string)=>s===paths[0])?paths[0]:majors[0];
      else return {path:'',reason:'商品包含多种用途，需核对',candidates:candidates.slice(0,3),needsReview:true};
    }else result=paths[0];
    reason='根据实际商品识别';
  }
  if(!result){result=first(m,rules.filter((r:CategoryRule)=>r.merchantOnly&&!r.rawOnly))||first(m,plain);reason='根据商户识别';}
  const structured=lines.some((line:string)=>CATALOG.labels.some((s:string)=>line===s||line.startsWith(s+' ')||line.startsWith(s+':')||line.startsWith(s+'：')));
  const page=structured?[productText(lines),field(lines,'账单分类'),lines.find((s:string)=>s.startsWith('理财通赎回')||s.startsWith('零钱通收益'))||'',lines.find((s:string)=>['淘宝','天猫','闲鱼','京东','拼多多','小红书'].includes(s))||''].join('\n'):text;
  if(!result){result=first(page,plain);reason='根据账单说明识别';}
  if(!result&&direction==='EXPENSE'&&goods)result=first(goods,CATALOG.productFallback);
  if(!result&&direction==='EXPENSE'&&m){if(field(lines,'账单分类')==='餐饮美食')result='餐饮';if(field(lines,'账单分类')==='数码电器')result='购物';}
  if(!result)result=first(m+'\n'+page,rules.filter((r:CategoryRule)=>r.rawOnly&&!r.merchantOnly));
  if(!result&&direction==='EXPENSE'){
    result=registerCategory(m,goods,lines);
    if(result)reason='门店收银与收款方登记行业一致';
  }
  if(result&&!candidates.includes(result))candidates.unshift(result);
  return {path:result,reason:result?reason:'信息不足，请选择分类',candidates:candidates.slice(0,3),needsReview:!result};
}
