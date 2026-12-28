import { OCRLine } from './OCRLayout';

function nearEdge(line:OCRLine,width:number):boolean {
  if(!(line.width>0&&line.height>0&&line.top>=0&&line.left>=0&&line.left+line.width<=width+1))return false;
  return line.height<=width*0.06&&line.width<=width*0.32&&line.width<=line.height*16&&
    (line.left+line.width<=width*0.38||line.left>=width*0.62);
}

// The system title and caption are stacked inside the same small window.
// A receipt price or a status on its own is never proof of an overlay.
function stacked(title:OCRLine,caption:OCRLine,width:number):boolean {
  const size=Math.max(title.height,caption.height);
  const gap=caption.top-title.top-title.height;
  if(size>Math.min(title.height,caption.height)*2||gap< -size*0.25||gap>size*1.1)return false;
  const left=Math.min(title.left,caption.left);
  const right=Math.max(title.left+title.width,caption.left+caption.width);
  if(left>width*0.16&&right<width*0.84)return false;
  if(right-left>width*0.34)return false;
  return Math.abs(title.left-caption.left)<=size||
    Math.abs(title.left+title.width/2-caption.left-caption.width/2)<=size;
}

const BALL_STATUS=/^(?:已记录|这笔已记过|已记过·点按查看|请先核对5笔|请回归账核对|请回归账查看|请打开退款详情|支付尚未完成|请返回归账核对|未识别到账单|请打开单笔详情|[单双]击识别账单|正在本机识别|请在应用内核对|请先切到支付账单详情)$/;
function ballPair(title:string,caption:string):boolean {
  if(title==='归账')return BALL_STATUS.test(caption);
  if(title==='这笔已记过')return caption==='点按查看';
  if(caption==='点按核对')return /^(?:疑似重复|账单待核对|已有待核对|已有草稿|金额待核|币种待核)$/.test(title);
  if(/^.{1,8}[·•.]核对$/.test(caption)){
    return /^(?:金额待核|币种待核|[+＋−－-](?:[¥￥]|[A-Z]{3})?\d{1,9}(?:\.\d{2})?)$/.test(title);
  }
  if(!/^.{1,11}[·•.]点按核对$/.test(caption))return false;
  return title==='金额待核'||/^[+＋−－-](?:[¥￥]|[A-Z]{3})?\d{1,9}(?:\.\d{2})?(?:[a-zA-Z0-9\u3400-\u9fff\u3040-\u30ff\uac00-\ud7a3＆&·-]{1,8}…?)?$/.test(title);
}

/** Recognize our own two-line NORMAL ball and the legacy compact logo in
 * screenshots from Photos. Keep each other OCR block intact, even when
 * the same amount or merchant also appears in the middle of the receipt. */
export function withoutBallOverlay(lines:OCRLine[],width:number):OCRLine[] {
  if(!Number.isFinite(width)||width<=0)return lines;
  const remove=new Set<OCRLine>();
  const edge=lines.filter((l:OCRLine)=>nearEdge(l,width));
  const captions=edge.filter((l:OCRLine)=>{
    const text=l.text.replace(/\s/g,'');
    return text.endsWith('核对')||text==='点按查看'||BALL_STATUS.test(text);
  });
  for(const line of edge){
    const text=line.text.replace(/\s/g,'');
    if(text==='归账'&&(line.left+line.width<=width*0.12||line.left>=width*0.88)&&
      line.width<=width*0.09&&line.width<=line.height*3.5)remove.add(line);
    if(!/^(?:归账|这笔已记过|账单待核对|已有待核对|已有草稿|金额待核|币种待核|[+＋−－-])/.test(text))continue;
    for(const caption of captions){
      if(stacked(line,caption,width)&&ballPair(text,caption.text.replace(/\s/g,''))){
        remove.add(line);remove.add(caption);
      }
    }
  }
  return lines.filter((line:OCRLine)=>!remove.has(line));
}
/** Remove only recognizable system chrome at the screen edge, never the receipt header/time. */
export function captureReceiptLines(lines:OCRLine[],width:number,height:number):OCRLine[] {
  if(!Number.isFinite(width)||!Number.isFinite(height)||width<=0||height<=0)return lines;
  return withoutBallOverlay(lines,width).filter((line:OCRLine)=>{
    const text=line.text.replace(/\s/g,'');
    const top=line.top>=0&&line.top+line.height<=height*0.055;
    const bottom=line.top>=height*0.96&&line.top+line.height<=height;
    const status=/^(?:\d{1,2}[:：]\d{2}|\d{1,3}%|(?:[\d.]+)?(?:KB\/s|MB\/s)|[45]G\+?|HD|VoLTE|Wi-?Fi)$/i.test(text);
    const own=/^(?:归账|[单双]击识别账单|正在本机识别|请在应用内核对|请先切到支付账单详情)$/.test(text);
    return !((top&&status)||((top||bottom)&&own));
  });
}
