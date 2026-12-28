import { common } from '@kit.AbilityKit';
import { fileIo, picker } from '@kit.CoreFileKit';
import { util } from '@kit.ArkTS';
import { zlib } from '@kit.BasicServicesKit';
import { pdfService } from '@kit.PDFKit';
import { readTransfer } from '../core/LedgerTransfer';
import { IMPORT_MAX_BYTES, ImportParsed, inspectImport, parseImport } from '../core/SmartImport';
import { ImportXMLFile, importZipEntries, importCRC32, workbookXML, legacyTextWorkbook, binaryXLS, pdfBillText } from '../core/ImportFiles';

export async function readBillBytes(uri:string):Promise<Uint8Array>{
 const file=await fileIo.open(uri,fileIo.OpenMode.READ_ONLY);
 try{const info=await fileIo.stat(file.fd);if(info.size<=0||info.size>IMPORT_MAX_BYTES)throw new Error('请选择不超过 20 MB 的账单文件');const buffer=new ArrayBuffer(info.size);let offset=0;while(offset<info.size){const part=new ArrayBuffer(Math.min(128*1024,info.size-offset));const count=await fileIo.read(file.fd,part);if(count===0)throw new Error('文件未完整读取，请重新选择');new Uint8Array(buffer).set(new Uint8Array(part,0,count),offset);offset+=count;}return new Uint8Array(buffer);}finally{await fileIo.close(file);}
}
export function decodeBillText(bytes:Uint8Array):string{
 const encodings=bytes[0]===255&&bytes[1]===254?['utf-16le']:bytes[0]===254&&bytes[1]===255?['utf-16be']:['utf-8','gb18030'];
 for(const encoding of encodings){try{const text=util.TextDecoder.create(encoding,{fatal:true}).decodeToString(bytes).replace(/^\uFEFF/,'');if(text.includes('\u0000'))continue;return text;}catch{}}
 throw new Error('文件编码无法识别，请重新导出为 UTF-8 CSV');
}
async function inflateEntry(data:Uint8Array,size:number):Promise<Uint8Array>{
 const zip=await zlib.createZip();const output=new ArrayBuffer(size+1);const stream:zlib.ZStream={nextIn:data.buffer.slice(data.byteOffset,data.byteOffset+data.byteLength),availableIn:data.byteLength,nextOut:output,availableOut:size+1};
 let initialized=false;try{const start=await zip.inflateInit2(stream,-15);if(start!==zlib.ReturnStatus.OK)throw new Error('无法初始化工作簿解压');initialized=true;const status=await zip.inflate(stream,zlib.CompressFlushMode.FINISH);const completed=await zip.getZStream();if(status!==zlib.ReturnStatus.STREAM_END||completed.totalOut!==size)throw new Error('工作簿解压长度不一致或文件损坏');return new Uint8Array(stream.nextOut||output,0,size);}finally{if(initialized)await zip.inflateEnd(stream);}
}
export async function decodeBillFile(bytes:Uint8Array,context:common.Context):Promise<string>{
 if(bytes[0]===80&&bytes[1]===75){const entries=importZipEntries(bytes);const files:ImportXMLFile[]=[];for(const entry of entries){if(!/^(?:xl\/workbook\.xml|xl\/_rels\/workbook\.xml\.rels|xl\/sharedStrings\.xml|xl\/worksheets\/[^/]+\.xml)$/.test(entry.name))continue;const decoded=entry.method===0?entry.compressed:await inflateEntry(entry.compressed,entry.size);if(decoded.length!==entry.size||importCRC32(decoded)!==entry.crc)throw new Error('工作簿校验失败，请重新导出');files.push({name:entry.name,text:decodeBillText(decoded)});}return workbookXML(files);}
 if(bytes[0]===0xD0&&bytes[1]===0xCF)return binaryXLS(bytes);
 if(bytes.length>=5&&String.fromCharCode(bytes[0],bytes[1],bytes[2],bytes[3],bytes[4])==='%PDF-'){
  const path=context.cacheDir+'/bill-'+util.generateRandomUUID(true)+'.pdf';
  try {
   const file=await fileIo.open(path,fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.CREATE|fileIo.OpenMode.TRUNC);
   try{const count=await fileIo.write(file.fd,bytes.buffer.slice(bytes.byteOffset,bytes.byteOffset+bytes.byteLength));if(count!==bytes.length)throw new Error('PDF 临时文件写入不完整');}finally{await fileIo.close(file);}
   const document=new pdfService.PdfDocument();
   try{const result=document.loadDocument(path);if(result===pdfService.ParseResult.PARSE_ERROR_PASSWORD)throw new Error('PDF 已加密，请解密后导入');if(result!==pdfService.ParseResult.PARSE_SUCCESS)throw new Error('PDF 无法读取，请重新导出');const count=document.getPageCount();if(count>300)throw new Error('PDF 超过 300 页，请按月份分批导入');const pages:string[]=[];let length=0;for(let i=0;i<count;i++){const text=document.getPage(i).getTextContent();length+=text.length;if(length>IMPORT_MAX_BYTES)throw new Error('PDF 文字超过 20 MB');pages.push(text);}return pdfBillText(pages);}finally{document.releaseDocument();}
  } finally {if(await fileIo.access(path))await fileIo.unlink(path);}
 }
 const text=decodeBillText(bytes);if(/<(?:\w+:)?Workbook\b|<html\b|<table\b/i.test(text.slice(0,4096)))return legacyTextWorkbook(text);return text;
}
export class BillFiles{
 private busy:boolean=false;
 async chooseAndRead(context:common.Context):Promise<ImportParsed|undefined>{if(this.busy)throw new Error('正在读取账单，请稍后');this.busy=true;try{const selected=await new picker.DocumentViewPicker(context).select({maxSelectNumber:1,fileSuffixFilters:['账单文件|.csv,.tsv,.txt,.xlsx,.xls,.pdf,.json']});if(!selected.length)return undefined;const text=await decodeBillFile(await readBillBytes(selected[0]),context);return text.trim().startsWith('{')?readTransfer(text):parseImport(inspectImport(text));}finally{this.busy=false;}}
}
