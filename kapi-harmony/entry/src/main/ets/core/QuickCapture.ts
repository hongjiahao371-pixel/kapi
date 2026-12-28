import { Receipt, returnedWechatOriginal, wechatRefundTitle, wechatRefund } from './Receipt';
import { receiptMerchantIdentity } from './Ledger';

export interface SharedImage {utd:string;uri?:string;}
const IMAGE_TYPES=['general.image','general.png','general.jpeg','general.bmp','general.webp','general.heif','general.heic'];
/** URI authority is granted by System Share, never by accepting a raw URI parameter from an arbitrary Want. */
export function sharedImageURI(records:SharedImage[]):string {
  if(records.length!==1)throw new Error('请一次分享一张账单截图');
  const r=records[0];const uri=r.uri||'';
  if(!IMAGE_TYPES.includes(r.utd)||!/^file:\/\/[^\s\x00-\x1f]+$/i.test(uri)||uri.length>4096)throw new Error('只支持系统分享的本机账单图片');
  return uri;
}
export interface CaptureAccess {api:number;captureGranted:boolean;ballGranted:boolean;ballSupported:boolean;}
export function captureAvailability(a:CaptureAccess):string {
  if(a.api<21)return '当前手机系统不支持直接截屏，请从截图分享或相册选择';
  if(!a.captureGranted)return '截屏权限未获授权，暂不能读取其他应用画面';
  return '截屏已授权，可进行单次识别';
}
export function ballAvailability(a:CaptureAccess,active:boolean=false,single:boolean=false):string {
  if(a.api<21||!a.ballSupported)return '当前设备不支持截屏闪控球';
  if(!a.ballGranted)return '闪控球需要华为开放权限并重新签名';
  if(!a.captureGranted)return '请先授权截屏';
  const gesture=single?'单击':'双击';
  return active?'已开启，切到单笔账单后'+gesture+'闪控球':'可开启，'+gesture+'识别一张账单';
}

export function captureBanner(editingCapture:boolean,count:number,shared:boolean):string {
  if(!editingCapture)return count>1?'待核对 '+count+' 笔 · 点此核对':'收到一张截图 · 点此核对';
  if(count>1)return '另有 '+(count-1)+' 笔待核对 · 查看下一笔';
  return shared?'收到新的分享 · 点此核对':'';
}

export function captureHint(issue:string):string {
  if(/原单已退还/.test(issue))return '请打开退款详情';
  if(/未完成的支付/.test(issue))return '支付尚未完成';
  if(/列表|多笔|单笔|已完成的账单|唯一的交易/.test(issue))return '请打开单笔详情';
  return '信息不全，请核对';
}
/** Automatic screen sources require explicit receipt structure, not merely an amount or payment word. */
export function captureReceiptIssue(r:Receipt):string {
  if(returnedWechatOriginal(r.raw))return '原单已退还，请打开退款详情';
  if(wechatRefundTitle(r.raw))return refundIssue(r);
  const issue=storedCaptureIssue(r);
  if(issue)return issue;
  const lines=r.raw.split('\n').map((s:string)=>s.replace(/\s/g,''));
  const status=lines.filter((s:string)=>/^(?:(?:当前|交易)状态[：:]?)?(?:(?:支付|交易|付款|转账|收款|退款|自动扣款)(?:成功|完成|到账)|等待确认收货)$/.test(s));
  if(lines.some((s:string)=>/^(?:账单列表|交易记录列表|全部账单明细|收支分析|还款成功|转账收款到余额宝|花呗主动还款|转入余额宝|余额宝转出|信用卡还款)/.test(s)))return '非消费明细或列表页不触发记账';
  if(r.timeCandidate&&!r.account)return '缺少有效付款方式';
  if(lines.some((s:string)=>/^(?:等待确认收货|自动扣款成功)$/.test(s))&&
    (!lines.includes('账单详情')||!lines.some((s:string)=>s.startsWith('支付时间'))||!lines.some((s:string)=>s.startsWith('付款方式'))||
    !r.occurredAt||!r.account||r.direction!=='EXPENSE'))return '缺少单笔已支付的凭据';
  if(status.length!==1)return '没有识别到唯一的交易成功状态';
  if(lines.some((s:string)=>/^(?:微信聊天|聊天记录|群聊的聊天记录|聊天详情|选择联系人|账单搜索|交易记录列表)$/.test(s)))return '聊天或列表页面不触发记账';
  if(lines.some((s:string)=>/^(?:(?:当前|交易|订单)状态[：:]?)?(?:待支付|待收款|等待收款|已取消|(?:交易|支付|付款|转账|退款|订单)(?:失败|取消|已取消|关闭|已关闭|中|处理中|待确认))$/.test(s)))return '未完成的支付不触发记账';
  const detail=lines.some((s:string)=>/^(?:账单详情|转账详情|交易详情|支付详情)$/.test(s));
  const fields=lines.some((s:string)=>/^(?:当前状态|交易状态|付款方式|支付方式|收款方全称|商户全称|交易单号|支付单号|交易号)/.test(s));
  if(!detail&&!fields)return '缺少独立的单笔交易字段';
  return '';
}

function refundIssue(r:Receipt):string {
  const parsed=wechatRefund(r.raw);
  if(!parsed||parsed.externalKey!==r.externalKey||parsed.amount!==r.amount||r.direction!=='INCOME'||
    parsed.merchant!==r.merchant||parsed.account!==r.account||parsed.occurredAt!==r.occurredAt||
    r.category?.path!=='退款'||r.timeCandidate||r.warnings.length)return '退款凭据不完整，请核对退款详情';
  return '';
}

// Keep persisted reviews readable across upgrades. Apply stricter checks only on intake.
export function storedCaptureIssue(r:Receipt):string {
  if(wechatRefundTitle(r.raw)&&!refundIssue(r))return '';
  const t=r.raw.replace(/\s+/g,'');
  // WeChat labels its single receipt navigation link “全部账单”. It is not
  // sufficient evidence of a list when the one receipt has all labelled fields.
  const lines=r.raw.split('\n').map((s:string)=>s.trim()).filter((s:string)=>!!s);
  const one=(label:string):boolean=>lines.filter((s:string)=>s.startsWith(label)).length===1;
  const timeCount=lines.filter((s:string)=>/^(?:支付|付款|交易|转账|到账|退款|收款|扣款)时间/.test(s)).length;
  const successCount=lines.filter((s:string)=>/^(?:(?:当前|交易)状态[：:]?\s*)?(?:支付|交易|付款|转账|收款|退款)(?:成功|完成|到账)$/.test(s)).length;
  // A weak/misread title is never enough. A single labelled Alipay receipt can
  // establish its structure with independent time, method, payee and status.
  const labelledDetail=!t.includes('全部账单')&&timeCount===1&&successCount===1&&one('支付时间')&&one('付款方式')&&one('收款方全称')&&
    /支付时间[：:\s]*20\d{2}[-/.年]\s*\d{1,2}[-/.月]\s*\d{1,2}日?\s+\d{1,2}[:：]\d{2}[:：]\d{2}/.test(r.raw);
  const wechatDetail=t.includes('全部账单')&&!!r.externalKey&&one('当前状态')&&one('支付时间')&&one('交易单号')&&one('支付方式')&&
    /当前状态[：:]?(?:支付成功|交易成功|收款成功|退款成功)/.test(t);
  if(timeCount>1||successCount>1)return '多笔交易页面不触发记账';
  const paidDetail=lines.includes('账单详情')&&one('支付时间')&&one('付款方式')&&!!r.occurredAt&&
    lines.filter((s:string)=>/^(?:等待确认收货|自动扣款成功)$/.test(s.replace(/\s/g,''))).length===1;
  if(!paidDetail&&((!wechatDetail&&!labelledDetail&&!/账单详情|转账详情|支付成功|支付完成/.test(t))||!/(?:支付|交易|付款|转账|收款|退款)(?:成功|完成|到账)/.test(t)))return '没有识别到已完成的账单详情';
  if(t.includes('账单列表')||(t.includes('全部账单')&&!t.includes('账单详情')&&!wechatDetail))return '列表页不触发记账';
  if(/待付款|等待付款|支付中|交易关闭|支付失败/.test(t))return '未完成的支付不触发记账';
  const needsTime=!!r.timeCandidate&&Number.isSafeInteger(r.timeCandidate)&&r.timeCandidate>0&&one('创建时间')&&one('付款方式')&&one('账单详情')&&one('交易成功')&&timeCount===0;
  if(!r.amount||!r.merchant||(!r.occurredAt&&!needsTime)||r.warnings.length)return '账单信息不完整，请从相册选择后核对';
  return '';
}
export function captureIdentityText(r:Receipt):string {
  return JSON.stringify([r.direction,r.amount,receiptMerchantIdentity(r.merchant),r.occurredAt||r.timeCandidate]);
}
export function receiptEvidenceText(r:Receipt):string {
  if(captureReceiptIssue(r)||!/(?:支付|付款|交易|转账|到账|退款|收款|扣款)时间[：:\s]*(?:20\d{2}[-/.年]\s*\d{1,2}[-/.月]\s*\d{1,2}日?\s*)?\d{1,2}[:：]\d{2}[:：]\d{2}/.test(r.raw))return '';
  return captureIdentityText(r);
}
export function liveViewFailure(code:number):string {
  if(code===401)return '实况窗参数未被系统接受，请在应用内核对';
  if(code===1003500005)return '本机实况窗权益未开通，请核对场景授权与调测设备';
  if(code===1003500004)return '系统实况窗开关未开启';
  if(code===801)return '此设备不支持实况窗';
  return '实况窗暂不可用，继续在应用内核对即可';
}

/** Binds one user action to the exact reviewed fields; an old card never confirms a changed bill. */
export class ReviewCardGuard {
  private token:string='';private snapshot:string='';private start:number=0;private until:number=0;
  arm(token:string,snapshot:string,now:number):void {
    this.clear();if(!/^[0-9a-f-]{36}$/i.test(token)||!snapshot||snapshot.length>32768||!Number.isSafeInteger(now)||now<=0)throw new Error('核对卡片参数无效');
    this.token=token;this.snapshot=snapshot;this.start=now;this.until=now+120000;
  }
  matches(token:string,snapshot:string,now:number):boolean{return !!this.token&&token===this.token&&snapshot===this.snapshot&&Number.isSafeInteger(now)&&now>=this.start&&now<this.until;}
  clear():void{this.token='';this.snapshot='';this.start=0;this.until=0;}
}
