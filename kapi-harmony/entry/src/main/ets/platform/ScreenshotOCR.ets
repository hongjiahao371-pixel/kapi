import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { fileIo } from '@kit.CoreFileKit';
import { image } from '@kit.ImageKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { textRecognition } from '@kit.CoreVisionKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { util } from '@kit.ArkTS';
import { Receipt, parseReceipt, attachScreenshotIdentity } from '../core/Receipt';
import { HoldingCandidate, parseHoldings } from '../core/Holdings';
import { OCRLine, OCRRegion, orderOCRLines, planOCRRegions } from '../core/OCRLayout';
import { receiptEvidenceText } from '../core/QuickCapture';
import { CLOUD_IMAGE_LIMIT } from '../core/CloudVision';
import { captureReceiptLines, withoutBallOverlay } from '../core/CaptureOCR';

// Distinguish recognition failure from losing access to a file or an invalid selection.
export class ReceiptReadFailure extends Error {
  constructor(message:string){super(message);}
}
let recognizing=false;

/** Crop first, then scale: API 12 compatible and bounded memory even for a long screenshot. */
export async function decodeOCRRegion(source:image.ImageSource,region:OCRRegion):Promise<image.PixelMap> {
  const pixels=await source.createPixelMap({editable:true,desiredPixelFormat:image.PixelMapFormat.RGBA_8888,
    desiredRegion:{x:region.x,y:region.y,size:{width:region.width,height:region.height}}});
  try{if(region.scale<1)await pixels.scale(region.scale,region.scale);return pixels;}
  catch(e){await pixels.release();throw e as Error;}
}

// Read a separate descriptor in bounded chunks: never mutate, copy or retain the selected image.
export async function screenshotFingerprint(uri:string):Promise<string> {
  const handle=await fileIo.open(uri,fileIo.OpenMode.READ_ONLY);
  try {
    const size=(await fileIo.stat(handle.fd)).size;
    if(size<=0||size>30*1024*1024)throw new Error('截图无效或超过 30 MB，请换一张截图');
    const digest=cryptoFramework.createMd('SHA256');
    const buffer=new ArrayBuffer(128*1024);
    while(true){
      const count=await fileIo.read(handle.fd,buffer);
      if(!count)break;
      await digest.update({data:new Uint8Array(buffer,0,count)});
    }
    const result=await digest.digest();
    return Array.from(result.data).map((v:number)=>v.toString(16).padStart(2,'0')).join('');
  }finally{await fileIo.close(handle);}
}

// Supplemental transaction evidence unifies a shared image and a later live screen frame.
// Keep the original file hash as primary identity so existing saved screenshots remain deduplicated.
export async function attachCaptureEvidence(receipt:Receipt):Promise<void>{
  const text=receiptEvidenceText(receipt);if(!text)return;const md=cryptoFramework.createMd('SHA256');await md.update({data:new util.TextEncoder().encodeInto(text)});const value=await md.digest();receipt.evidenceKey=Array.from(value.data).map((v:number)=>v.toString(16).padStart(2,'0')).join('');
}

// Screenshots are already PixelMaps. Avoid JPEG artifacts in small text and
// long payment IDs. Ownership of the frame stays with the capture caller.
export async function recognizeScreenFrame(frame:image.PixelMap):Promise<Receipt> {
  const info=await frame.getImageInfo();
  const w=info.size.width,h=info.size.height;
  const scale=Math.min(1,1280/w,2600/h);
  if(scale<1)await frame.scale(scale,scale);
  return recognizeInput(undefined,frame,undefined,true);
}

export async function recognizeReceipt(source:image.ImageSource,onLines?:((lines:OCRLine[])=>void),screenCapture:boolean=false):Promise<Receipt> {
  return recognizeInput(source,undefined,onLines,screenCapture);
}

async function recognizeInput(source:image.ImageSource|undefined,frame:image.PixelMap|undefined,onLines:((lines:OCRLine[])=>void)|undefined,screenCapture:boolean):Promise<Receipt> {
  if(recognizing)throw new Error('正在识别，请稍后');
  recognizing=true;
  let initialized=false;
  const started=Date.now();
  let stage='decode';
  try {
    if(!frame&&!source)throw new Error('截图不可用，请重新识别');
    const info=frame?await frame.getImageInfo():await (source as image.ImageSource).getImageInfo();
    const regions:OCRRegion[]=frame?[{x:0,y:0,width:info.size.width,height:info.size.height,scale:1}]:planOCRRegions(info.size.width,info.size.height);
    stage='init';
    initialized=await textRecognition.init();
    if(!initialized)throw new Error('此设备暂时无法启动端侧文字识别，请手动记账');
    const lines:OCRLine[]=[];const fallback:string[]=[];
    for(const region of regions){
      stage='decode';
      const pixels=frame||await decodeOCRRegion(source as image.ImageSource,region);
      try{
        stage='recognize';
        const result=await textRecognition.recognizeText({pixelMap:pixels},{isDirectionDetectionSupported:false});
        for(const block of result.blocks)for(const line of block.lines){
          if(!line.cornerPoints.length)continue;
          const xs=line.cornerPoints.map((p:textRecognition.PixelPoint)=>p.x/region.scale);
          const ys=line.cornerPoints.map((p:textRecognition.PixelPoint)=>p.y/region.scale+region.y);
          lines.push({text:line.value,left:Math.min(...xs),top:Math.min(...ys),width:Math.max(...xs)-Math.min(...xs),height:Math.max(...ys)-Math.min(...ys)});
        }
        fallback.push(result.value);
      }finally{if(!frame)await pixels.release();}
    }
    const text=screenCapture?orderOCRLines(captureReceiptLines(lines,info.size.width,info.size.height)):(orderOCRLines(withoutBallOverlay(lines,info.size.width))||fallback.join('\n'));
    if(onLines)onLines(lines);
    if(!text.trim())throw new Error('没有读到文字，请选择清晰的账单详情截图');
    stage='parse';
    const receipt=parseReceipt(text);
    // Only stage, duration and counts are logged, never screenshot text, amount, name or order number.
    hilog.info(0x0000,'GuizhangOCR','completed ms=%{public}d tiles=%{public}d warnings=%{public}d',Date.now()-started,regions.length,receipt.warnings.length);
    return receipt;
  } catch(e) {
    const error=e as Error;const code=(e as OCRSystemError).code||0;
    hilog.warn(0x0000,'GuizhangOCR','failed stage=%{public}s code=%{public}d ms=%{public}d',stage,code,Date.now()-started);
    if(stage==='init'||stage==='recognize'){
      if(code===200||error.message?.includes('timed out'))throw new ReceiptReadFailure('系统文字识别超时，请稍后重试。本次没有入账');
      if(code===1001400002||stage==='init')throw new ReceiptReadFailure('系统文字识别暂不可用，请稍后重试。本次没有入账');
      throw new ReceiptReadFailure('未能读清截图，请核对原图。本次没有入账');
    }
    throw new Error(error.message||'系统文字识别暂时不可用，请手动记账');
  } finally {
    try{if(initialized)await textRecognition.release();}catch{}
    recognizing=false;
  }
}
interface OCRSystemError {code?:number;}

/** Explicitly selected URI only. The JPEG is bounded, re-encoded and kept in memory, never persisted. */
export async function prepareScreenshotJPEG(uri:string):Promise<string> {
  const file=await fileIo.open(uri,fileIo.OpenMode.READ_ONLY);
  let source:image.ImageSource|undefined;let pixels:image.PixelMap|undefined;let packer:image.ImagePacker|undefined;
  try{
    const stat=await fileIo.stat(file.fd);if(stat.size<=0||stat.size>30*1024*1024)throw new Error('截图无效或超过 30 MB，请换一张截图');
    source=image.createImageSource(file.fd);const info=await source.getImageInfo();const w=info.size.width,h=info.size.height;
    if(w<=0||h<=0||w>80000||h>80000||w*h>150000000)throw new Error('图片尺寸过大，请分段选择截图');
    const scale=Math.min(1,3600/Math.max(w,h));
    pixels=await source.createPixelMap({desiredSize:{width:Math.max(1,Math.round(w*scale)),height:Math.max(1,Math.round(h*scale))},desiredPixelFormat:image.PixelMapFormat.RGBA_8888});
    packer=image.createImagePacker();const bytes=await packer.packing(pixels,{format:'image/jpeg',quality:90,bufferSize:CLOUD_IMAGE_LIMIT+1});
    if(bytes.byteLength>CLOUD_IMAGE_LIMIT)throw new Error('压缩后的截图仍过大，请分段选择');
    return new util.Base64Helper().encodeToStringSync(new Uint8Array(bytes));
  }finally{
    try{if(packer)await packer.release();}catch{}try{if(pixels)await pixels.release();}catch{}try{if(source)await source.release();}catch{}await fileIo.close(file);
  }
}
export class ScreenshotOCR {
  private busy:boolean=false;
  async chooseImages(limit:number=10):Promise<string[]> {
    if(!Number.isInteger(limit)||limit<1||limit>10)throw new Error('每批最多10张截图');
    if(this.busy)throw new Error('正在识别，请稍后');this.busy=true;
    try{const selected=await new photoAccessHelper.PhotoViewPicker().select({MIMEType:photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE,maxSelectNumber:limit});return selected.photoUris;}
    finally{this.busy=false;}
  }
  async chooseImage():Promise<string|undefined> {
    if(this.busy)throw new Error('正在识别，请稍后');this.busy=true;
    try{const selected=await new photoAccessHelper.PhotoViewPicker().select({MIMEType:photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE,maxSelectNumber:1});return selected.photoUris[0];}
    finally{this.busy=false;}
  }
  async readURI(uri:string,onLines?:((lines:OCRLine[])=>void),fingerprint:string=''):Promise<Receipt> {
    if(this.busy)throw new Error('正在识别，请稍后');
    this.busy=true;
    let file:fileIo.File|undefined;
    let source:image.ImageSource|undefined;
    try {
      file=await fileIo.open(uri,fileIo.OpenMode.READ_ONLY);
      const stat=await fileIo.stat(file.fd);if(stat.size<=0||stat.size>30*1024*1024)throw new Error('图片无效或超过 30 MB，请分段选择');
      source=image.createImageSource(file.fd);
      const receipt=await recognizeReceipt(source,onLines);
      if(!receipt.externalKey)attachScreenshotIdentity(receipt,fingerprint||await screenshotFingerprint(uri));
      await attachCaptureEvidence(receipt);return receipt;
    } finally {
      try{if(source)await source.release();}catch{}
      try{if(file)await fileIo.close(file);}catch{}
      this.busy=false;
    }
  }
  async readHoldingsURI(uri:string):Promise<HoldingCandidate[]> {
    let lines:OCRLine[]=[];const receipt=await this.readURI(uri,(found:OCRLine[])=>{lines=found;});return parseHoldings(receipt.raw,lines);
  }
  async chooseAndRead():Promise<Receipt|undefined> {const uri=await this.chooseImage();return uri?this.readURI(uri):undefined;}
}
