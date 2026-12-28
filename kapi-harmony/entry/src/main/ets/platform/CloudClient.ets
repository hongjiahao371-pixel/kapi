import { RepoCandidate, REPO_PROMPT, parseCloudRepos } from '../core/ReverseRepo';
import { rcp } from '@kit.RemoteCommunicationKit';
import { util } from '@kit.ArkTS';
import { promptAction } from '@kit.ArkUI';
import { Receipt, attachScreenshotIdentity } from '../core/Receipt';
import { CloudConfig, CloudHoldingCandidate, CLOUD_RESPONSE_LIMIT, billPrompt, HOLDINGS_PROMPT, cloudWire, cloudContent, parseCloudReceipt, parseCloudHoldings, cloudHTTPError, retryCompletionTokens } from '../core/CloudVision';
import { prepareScreenshotJPEG, screenshotFingerprint } from './ScreenshotOCR';
import { diagnostics, DiagnosticEvent } from './Diagnostics';

interface NetworkError {code?:number;}
/** Every public upload requires its own native confirmation of the exact destination and selected payload type. */
export class CloudClient {
  private confirmDialog?:(options:promptAction.ShowDialogOptions)=>Promise<promptAction.ShowDialogSuccessResponse>;
  constructor(confirmDialog?:(options:promptAction.ShowDialogOptions)=>Promise<promptAction.ShowDialogSuccessResponse>){
    this.confirmDialog=confirmDialog;
  }
  private session:rcp.Session|undefined;
  private busy:boolean=false;
  private cancelled:boolean=false;
  cancel():void {this.cancelled=true;try{this.session?.close();}catch{}}
  private checkCancellation():void {if(this.cancelled)throw new Error('已取消云端识别，本次没有入账');}
  private begin():number {if(this.busy)throw new Error('正在识别，请稍后');this.busy=true;this.cancelled=false;return Date.now();}
  private finish(event:DiagnosticEvent,start:number,ok:boolean,count:number=0):void {diagnostics.record(event,this.cancelled?'cancelled':ok?'ok':'failed',Date.now()-start,count);this.busy=false;}
  private async confirm(config:CloudConfig,description:string):Promise<CloudConfig> {
    // Copy before awaiting the dialog so later settings edits cannot change the approved destination or key.
    const snapshot:CloudConfig={baseURL:config.baseURL,model:config.model,apiKey:config.apiKey,cloudOnlyScreenshots:config.cloudOnlyScreenshots};
    const wire=cloudWire(snapshot,'确认本次上传');
    const options:promptAction.ShowDialogOptions={title:'发送到云端识别',message:description+'\n\n接口：'+wire.url+'\n模型：'+snapshot.model+'\n\n该接口会收到以上内容，可能产生模型调用费用。识别后仍需逐项核对，取消不会发送。',buttons:[{text:'取消',color:'#65758B'},{text:'同意本次发送',color:'#167B69'}]};
    const decision=this.confirmDialog?await this.confirmDialog(options):await promptAction.showDialog(options);
    if(decision.index!==1)this.cancelled=true;this.checkCancellation();return snapshot;
  }
  private async request(prompt:string,config:CloudConfig,jpeg:string=''):Promise<string> {
    for(let attempt=0;attempt<2;attempt++){
      this.checkCancellation();const wire=cloudWire(config,prompt,jpeg,attempt>0);
      const session=rcp.createSession({requestConfiguration:{transfer:{autoRedirect:false,timeout:{connectMs:15000,transferMs:90000,inactivityMs:30000}}}});
      this.session=session;let response:rcp.Response;let bytes=0;let oversized=false;const chunks:Uint8Array[]=[];
      const request=new rcp.Request(wire.url,'POST',wire.headers,wire.body);
      request.destination=(incoming:ArrayBuffer):void=>{
        bytes+=incoming.byteLength;if(bytes>CLOUD_RESPONSE_LIMIT){oversized=true;session.close();throw new Error('response-limit');}
        chunks.push(new Uint8Array(incoming).slice());
      };
      try{response=await session.fetch(request);}
      catch(e){this.checkCancellation();if(oversized)throw new Error('接口响应超过 2 MB，已停止接收');const code=(e as NetworkError).code||0;throw new Error(code===1007900028?'云端识别超时，请稍后重试':'无法连接云端接口，请检查网络和接口地址');}
      finally{try{session.close();}catch{}this.session=undefined;}
      this.checkCancellation();if(oversized)throw new Error('接口响应超过 2 MB，已停止接收');
      const buffer=new Uint8Array(bytes);let offset=0;for(const chunk of chunks){buffer.set(chunk,offset);offset+=chunk.length;}
      const raw=new util.TextDecoder('utf-8').decodeToString(buffer);
      if(attempt===0&&retryCompletionTokens(response.statusCode,wire.protocol,raw))continue;
      if(response.statusCode<200||response.statusCode>=300)throw new Error(cloudHTTPError(response.statusCode));
      return cloudContent(raw,wire.protocol);
    }
    throw new Error('接口未完成识别，请核对配置');
  }
  // A constant synthetic receipt is drawn in memory. No image picker,
  // screenshot permission, ledger handle or user-supplied URI is involved.
  private probeJPEG():string {
    const canvas=new OffscreenCanvasRenderingContext2D(460,340,new RenderingContextSettings(true));
    canvas.fillStyle='#FFFFFF';canvas.fillRect(0,0,460,340);
    canvas.fillStyle='#161616';canvas.font='28px sans-serif';
    canvas.fillText('TEST STORE',24,60);
    canvas.fillText('Payment successful',24,128);
    canvas.fillText('Paid CNY 12.34',24,200);
    canvas.fillText('2026-10-10 12:30:00',24,275);
    const uri=canvas.toDataURL('image/jpeg',0.85);
    const prefix='data:image/jpeg;base64,';
    if(!uri.startsWith(prefix)||uri.length<=prefix.length)throw new Error('测试图片生成失败，未发送');
    return uri.slice(prefix.length);
  }
  async probe(config:CloudConfig,vision:boolean):Promise<string> {
    const start=this.begin();let ok=false;
    try{
      const key=config.apiKey.trim();
      if(key&&(!/^https:\/\//i.test(config.baseURL.trim())||config.baseURL.includes(key)||config.model.includes(key)))throw new Error('使用密钥时请填写 HTTPS 地址，并只在 API Key 栏填写密钥');
      const approved=await this.confirm(config,vision?
        '将发送本机生成的虚构商店付款测试图和识别提示。不读取相册、屏幕或账本，不会保存交易。':
        '将发送固定的连通性测试文字。不读取相册、屏幕或账本，不会保存交易。');
      const jpeg=vision?this.probeJPEG():'';
      const prompt=vision?'读取测试图中实际支付的金额和收支方向。仅返回 JSON，字段 amount 为数字，direction 为 EXPENSE 或 INCOME，currency 为 ISO 币种代码。':'这是接口连通性测试。请只返回 {"status":"pong"}。';
      const raw=await this.request(prompt,approved,jpeg);
      this.checkCancellation();
      if(vision){
        let matched=false;
        try{const r=parseCloudReceipt(raw);matched=r.amount==='12.34'&&r.direction==='EXPENSE';}catch{}
        if(!matched)throw new Error('接口已响应，但合成图金额或方向不符，请核对视觉模型');
      }
      // Never echo model output or request details into settings or diagnostics.
      ok=true;
      return vision?'识图通过，读出测试支出 ¥12.34':'连接成功，文字接口已响应。图片能力请单独测试';
    }finally{this.finish(vision?'cloud_bill':'cloud_text',start,ok);}
  }
  async bill(uri:string,config:CloudConfig):Promise<Receipt> {
    const start=this.begin();let ok=false;
    try{const approved=await this.confirm(config,'将当前由你选择的一张账单截图发送到下列接口，其中可能包含金额、商户、支付时间和交易单号。');
      const jpeg=await prepareScreenshotJPEG(uri);this.checkCancellation();const receipt=parseCloudReceipt(await this.request(billPrompt(),approved,jpeg));
      if(!receipt.externalKey)attachScreenshotIdentity(receipt,await screenshotFingerprint(uri));this.checkCancellation();ok=true;return receipt;
    }finally{this.finish('cloud_bill',start,ok,ok?1:0);}
  }
  async holdings(uri:string,config:CloudConfig):Promise<CloudHoldingCandidate[]> {
    const start=this.begin();let ok=false;let count=0;
    try{const approved=await this.confirm(config,'将当前由你选择的一张持仓截图发送到下列接口，其中可能包含基金名称、份额、成本和收益。');
      const jpeg=await prepareScreenshotJPEG(uri);this.checkCancellation();const result=parseCloudHoldings(await this.request(HOLDINGS_PROMPT,approved,jpeg));count=result.length;ok=true;return result;
    }finally{this.finish('cloud_holdings',start,ok,count);}
  }
  async repos(uri:string,config:CloudConfig):Promise<RepoCandidate[]> {
    const start=this.begin();let ok=false;let count=0;
    try{const approved=await this.confirm(config,'将当前选择的一张逆回购记录截图发送到下列接口，其中可能包含本金、日期、利率及收益。');const jpeg=await prepareScreenshotJPEG(uri);this.checkCancellation();const result=parseCloudRepos(await this.request(REPO_PROMPT,approved,jpeg));this.checkCancellation();count=result.length;ok=true;return result;}finally{this.finish('cloud_holdings',start,ok,count);}
  }
  async text(prompt:string,config:CloudConfig,description:string='将本次待分析的文字发送到下列接口，其中可能包含所选账单的商户、备注和分类，不会读取其他账单或照片。'):Promise<string> {
    const start=this.begin();let ok=false;
    try{const approved=await this.confirm(config,description);
      const result=await this.request(prompt,approved);ok=true;return result;
    }finally{this.finish('cloud_text',start,ok);}
  }
}
