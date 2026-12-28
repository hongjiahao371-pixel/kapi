import {cryptoFramework} from '@kit.CryptoArchitectureKit';
import {util} from '@kit.ArkTS';
export interface ProInfo {id:string;holder:string;}
interface LicensePayload {id:string;holder:string;product:string;permanent:boolean;}
const PUBLIC_KEY='MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAETWQ/vgIUK7zPYZFxdWzY7DxaHw6RUVefPoPlbAFC8Fj7dyuliHrCwu8jn1AdWQ/XriPfN7JCgFZs4xk5eM6vrA==';
function decode(s:string):Uint8Array {if(!s||!/^[A-Za-z0-9+/_-]+={0,2}$/.test(s)||s.replace(/=+$/,'').length%4===1)throw new Error('激活码编码无效');let v=s.replace(/-/g,'+').replace(/_/g,'/');while(v.length%4)v+='=';try{return new util.Base64Helper().decodeSync(v);}catch{throw new Error('激活码编码无效');}}
export async function verifyPro(code:string,key:string=PUBLIC_KEY):Promise<ProInfo> {
 if(code.length<32||code.length>4096)throw new Error('激活码无效');const parts=code.trim().split('.');if(parts.length!==3||parts[0]!=='GZ1')throw new Error('激活码格式无效');
 const content=decode(parts[1]),sig=decode(parts[2]);const pair=await cryptoFramework.createAsyKeyGenerator('ECC256').convertKey({data:decode(key)},null);
 const verifier=cryptoFramework.createVerify('ECC256|SHA256');await verifier.init(pair.pubKey);if(!await verifier.verify({data:content},{data:sig}))throw new Error('激活码签名无效');
 let data:LicensePayload;try{data=JSON.parse(new util.TextDecoder('utf-8').decodeToString(content)) as LicensePayload;}catch{throw new Error('激活码内容无效');}
 if(!data||typeof data!=='object'||data.product!=='guizhang-pro'||data.permanent!==true||typeof data.id!=='string'||data.id.length<8||data.id.length>80||typeof data.holder!=='string'||!data.holder.trim()||data.holder.length>80||/[\x00-\x1f\x7f]/.test(data.id+data.holder))throw new Error('激活码内容无效');
 return {id:data.id,holder:data.holder.trim()};
}
