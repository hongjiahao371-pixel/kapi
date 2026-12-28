import { OCRLine } from './OCRLayout';
import { HoldingCandidate } from './Holdings';
import { decimalText, decimalProductMinor, signedMoney, safe } from './Finance';

function clean(s:string):string{return s.normalize('NFKC').replace(/\s+/g,'').replace(/[−﹣–—]/g,'-');}
function cy(l:OCRLine):number{return l.top+l.height/2;}
function numeric(s:string):boolean{return !/\d\s+\d/.test(s.normalize('NFKC'))&&/^[+-]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,8})?$/.test(clean(s));}
function decimal(s:string):string{return clean(s).replace(/,/g,'');}
function label(s:string):string{return clean(s).replace(/持仓[∕⁄|\\]?可用/g,'持仓/可用').replace(/成本[∕⁄|\\]?现价/g,'成本/现价');}
function aligned(a:OCRLine,b:OCRLine):boolean{return Math.abs(cy(a)-cy(b))<Math.max(a.height,b.height)*0.72;}
/** Only a coherent labelled broker table is accepted. No flattened-row guesses. */
export function parseBrokerHoldings(lines:OCRLine[]):HoldingCandidate[]|null {
  function header(token:string,y:number|null=null):OCRLine|undefined {
    const line=lines.find((l:OCRLine)=>label(l.text).includes(token)&&(y===null||Math.abs(cy(l)-y)<=l.height));
    if(!line){
      if(!token.includes('/'))return undefined;
      const parts=token.split('/');
      for(const first of lines){
        if(!clean(first.text).endsWith(parts[0])&&!clean(first.text).endsWith(parts[0]+'/'))continue;
        if(y!==null&&Math.abs(cy(first)-y)>first.height)continue;
        const next=lines.find((l:OCRLine)=>aligned(l,first)&&l.left>first.left&&l.left-first.left-first.width<first.height*2&&clean(l.text).replace(/^\//,'').startsWith(parts[1]));
        if(next)return {text:token,left:first.left,top:first.top,width:next.left+next.width-first.left,height:first.height};
      }
      return undefined;
    }
    const text=label(line.text),start=text.indexOf(token);
    function weight(s:string):number{return Array.from(s).reduce((a:number,c:string)=>a+(c.charCodeAt(0)>255?1:0.55),0);}
    const total=Math.max(1,weight(text)),left=line.left+line.width*weight(text.slice(0,start))/total;
    return {text:token,left:left,top:line.top,width:line.width*weight(token)/total,height:line.height};
  }
  const qh=header('持仓/可用');if(!qh)return null;
  const ph=header('成本/现价',cy(qh)),gh=header('盈亏',cy(qh)),vh=header('市值',cy(qh));
  if(!ph||!gh||!vh||!(vh.left<gh.left&&gh.left<qh.left&&qh.left<ph.left))return [];
  const gx=gh.left+gh.width/2,qx=qh.left+qh.width/2,px=ph.left+ph.width/2;
  const gb=(vh.left+gx)/2,qb=(gx+qx)/2,pb=(qx+px)/2;
  const bottom=Math.max(qh.top+qh.height,ph.top+ph.height,gh.top+gh.height,vh.top+vh.height);
  const endOfTable=lines.filter((l:OCRLine)=>/已清仓|清仓记录/.test(clean(l.text))||
    l.top>bottom&&/持仓管理|资产分析/.test(clean(l.text)))
    .reduce((first:number,l:OCRLine)=>Math.min(first,l.top),Number.MAX_VALUE);
  const body=lines.filter((l:OCRLine)=>l.top>bottom&&l.top<endOfTable);
  const names=body.filter((l:OCRLine)=>l.left<gb&&/[\u4e00-\u9fff]/.test(l.text)&&
    !/查看|清仓|持仓管理|批量|资讯|资产分析|首页|行情|交易|理财|总市值|总资产/.test(l.text)).sort((a:OCRLine,b:OCRLine)=>a.top-b.top);
  if(names.length>20)throw new Error('一张截图最多识别 20 项持仓');
  const result:HoldingCandidate[]=[];
  names.forEach((name:OCRLine,index:number)=>{
    const end=names[index+1]?.top||name.top+name.height*6;
    const row=body.filter((l:OCRLine)=>cy(l)>=cy(name)-name.height/2&&cy(l)<end&&l.top<name.top+name.height*6);
    function values(from:number,to:number):OCRLine[]{return row.filter((l:OCRLine)=>l.left>=from&&l.left+l.width/2<to&&numeric(l.text)).sort((a:OCRLine,b:OCRLine)=>cy(a)-cy(b));}
    const qs=values(qb,pb),prices=values(pb,Number.MAX_VALUE),vs=values(0,gb),gs=values(gb,qb);
    if(qs.length<1||qs.length>2||prices.length!==2||vs.length!==1||gs.length!==1)return;
    // The upper line carries shares held and average cost. Never promote the lower (available) count.
    if(!aligned(prices[0],name)||!aligned(gs[0],prices[0])||!aligned(qs[0],prices[0])||
      aligned(prices[0],prices[1])||!aligned(vs[0],prices[1])||qs[1]&&!aligned(qs[1],prices[1]))return;
    try {
      const quantity=decimalText(decimal(qs[0].text)),available=qs[1]?decimalText(decimal(qs[1].text)):'';
      const avg=decimalText(decimal(prices[0].text)),price=decimalText(decimal(prices[1].text));
      const value=signedMoney(decimal(vs[0].text)),profit=signedMoney(decimal(gs[0].text));
      if(!Number.isInteger(Number(quantity))||value<0||(available&&(!Number.isInteger(Number(available))||Number(available)>Number(quantity))))return;
      const warnings=['券商快照，请核对代码、沪深市场与截图日期；可用数量不是实际持仓'];
      const securityName=clean(name.text).replace(/ETF/gi,'ETF').replace(/LOF/gi,'LOF');
      // A wide box with few recognised glyphs can indicate a missing character, never evidence of its identity.
      if(/^[\u4e00-\u9fff]{2,4}$/.test(securityName)&&name.width>name.height*securityName.length)
        warnings.push('证券名称可能漏字，请对照截图和证券代码核对全名');
      const c:HoldingCandidate={name:securityName,unitCost:avg,code:'',market:'EXCHANGE',quantity:quantity,costMinor:decimalProductMinor(avg,quantity),marketValueMinor:value,profitMinor:profit,
        currentPrice:price,availableQuantity:available,importable:quantity!=='0',basis:'截图成本价 '+avg+' × 实际持仓 '+quantity+'（按分四舍五入；不采用现价）',warnings:warnings};
      const pricePlaces=(decimal(prices[1].text).split('.')[1]||'').length;
      const quoteTolerance=Math.max(2,Math.ceil(Number(quantity)*Math.pow(10,-Math.max(2,pricePlaces))*50));
      if(Math.abs(decimalProductMinor(price,quantity)-value)>quoteTolerance){
        c.quantity='';c.costMinor=null;c.basis='市值与持仓/现价不一致，请核对';c.warnings.push('数字列可能误读，未填股数及成本');
      }else if(c.costMinor!==null){
        const costPlaces=(decimal(prices[0].text).split('.')[1]||'').length;
        const tolerance=Math.max(2,Math.ceil(Number(quantity)*Math.pow(10,-costPlaces)*50)+2);
        if(Math.abs(safe(value-profit)-c.costMinor)>tolerance)c.warnings.push('市值减券商盈亏与成本价口径不同；差额未自动计为手续费，请核对');
      }
      if(!c.importable){c.costMinor=null;c.warnings.push('持仓为零，默认不导入已清仓记录');}
      result.push(c);
    }catch{} // Invalid or overflowing numeric cells remain unimported.
  });
  return result;
}
