import { common } from '@kit.AbilityKit';
import { fileIo, fileUri, picker } from '@kit.CoreFileKit';
import { image } from '@kit.ImageKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { voucherFile, newVoucherName, VOUCHER_BYTES } from '../core/PrivateVoucher';

function directory(ctx:common.Context):string{return ctx.filesDir+'/local-vouchers-v1';}
function pathFor(ctx:common.Context,key:string,name:string):string {
  if(!voucherFile(key,name))throw new Error('请重新选择当前账单的凭证');
  return directory(ctx)+'/'+name;
}
export function voucherURI(ctx:common.Context,key:string,name:string):string{
  return fileUri.getUriFromPath(pathFor(ctx,key,name));
}
export async function voucherNames(ctx:common.Context,key:string):Promise<string[]> {
  const dir=directory(ctx);
  if(!await fileIo.access(dir))return [];
  return (await fileIo.listFile(dir)).filter((v:string)=>voucherFile(key,v)).sort();
}
async function selectedJPEG(uri:string):Promise<ArrayBuffer>{
  const file=await fileIo.open(uri,fileIo.OpenMode.READ_ONLY);
  let source:image.ImageSource|undefined,pixels:image.PixelMap|undefined,packer:image.ImagePacker|undefined;
  try{
    const size=(await fileIo.stat(file.fd)).size;
    if(size<=0||size>24*1024*1024)throw new Error('请选择 24 MB 以内的照片或截图');
    source=image.createImageSource(file.fd);
    const info=await source.getImageInfo();
    const w=info.size.width,h=info.size.height;
    if(w<=0||h<=0||w*h>50000000||Math.max(w,h)>32000)throw new Error('请裁剪后再添加');
    const scale=Math.min(1,2560/Math.max(w,h));
    pixels=await source.createPixelMap({desiredSize:{width:Math.max(1,Math.round(w*scale)),height:Math.max(1,Math.round(h*scale))},desiredPixelFormat:image.PixelMapFormat.RGBA_8888});
    // Encode from pixels, never persist the picker URI, original EXIF or GPS tags.
    packer=image.createImagePacker();
    return await packer.packing(pixels,{format:'image/jpeg',quality:88,bufferSize:VOUCHER_BYTES+1});
  }finally{
    try{if(packer)await packer.release();}catch{}
    try{if(pixels)await pixels.release();}catch{}
    try{if(source)await source.release();}catch{}
    await fileIo.close(file);
  }
}
async function writeImage(target:string,bytes:ArrayBuffer,create:boolean):Promise<void>{
  const file=await fileIo.open(target,fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC|(create?fileIo.OpenMode.CREATE:0));
  try{
    let done=0;
    while(done<bytes.byteLength){
      const n=await fileIo.write(file.fd,bytes.slice(done,done+256*1024));
      if(!n)throw new Error('凭证未完整写入，请检查存储空间');
      done+=n;
    }
    await fileIo.fsync(file.fd);
  }finally{await fileIo.close(file);}
}
export async function storeVoucher(ctx:common.Context,key:string,uri:string,guard:()=>void):Promise<void>{
  const bytes=await selectedJPEG(uri);
  const hash=cryptoFramework.createMd('SHA256');
  await hash.update({data:new Uint8Array(bytes)});
  const digest=Array.from((await hash.digest()).data).map((v:number)=>v.toString(16).padStart(2,'0')).join('');
  const dir=directory(ctx);
  if(!await fileIo.access(dir))await fileIo.mkdir(dir,true);
  const name=newVoucherName(key,digest,await voucherNames(ctx,key),bytes.byteLength);
  const target=pathFor(ctx,key,name),tmp=target+'.tmp';
  guard();
  try{
    await writeImage(tmp,bytes,true);
    guard();
    await fileIo.rename(tmp,target);
  }finally{try{if(await fileIo.access(tmp))await fileIo.unlink(tmp);}catch{}}
}
export async function unlinkVoucher(ctx:common.Context,key:string,name:string):Promise<void>{
  await fileIo.unlink(pathFor(ctx,key,name));
}
export async function exportVoucher(ctx:common.Context,key:string,name:string,guard:()=>void):Promise<boolean>{
  const path=pathFor(ctx,key,name);
  const selected=await new picker.DocumentViewPicker(ctx).save({newFileNames:['归账凭证-'+Date.now()+'.jpg']});
  if(selected.length!==1)return false;
  guard();
  const file=await fileIo.open(path,fileIo.OpenMode.READ_ONLY);
  try{
    const size=(await fileIo.stat(file.fd)).size;
    if(size<1||size>VOUCHER_BYTES)throw new Error('凭证大小异常');
    const bytes=new ArrayBuffer(size);
    if(await fileIo.read(file.fd,bytes)!==size)throw new Error('读取不完整，请重新导出');
    guard();
    await writeImage(selected[0],bytes,false);
    return true;
  }finally{await fileIo.close(file);}
}
