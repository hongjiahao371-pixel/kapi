import { IMPORT_FIELDS, IMPORT_FIELD_LABELS, IMPORT_MAX_BYTES, ImportTable, inferImportColumns, inspectImport } from './SmartImport';
export interface ImportZipEntry {name:string;method:number;crc:number;size:number;compressed:Uint8Array;}
export interface ImportXMLFile {name:string;text:string;}
function checked(view:DataView,offset:number,length:number):void{if(offset<0||offset+length>view.byteLength)throw new Error('账单文件结构不完整');}
function u16(view:DataView,p:number):number{checked(view,p,2);return view.getUint16(p,true);}
function u32(view:DataView,p:number):number{checked(view,p,4);return view.getUint32(p,true);}
/** Read ZIP metadata without extracting anything to disk; ZIP64/encryption are rejected. */
export function importZipEntries(bytes:Uint8Array):ImportZipEntry[]{
 if(bytes.length>IMPORT_MAX_BYTES)throw new Error('账单超过 20 MB');const v=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);let end=-1;
 for(let p=bytes.length-22;p>=Math.max(0,bytes.length-65557);p--)if(u32(v,p)===0x06054b50&&p+22+u16(v,p+20)===bytes.length){end=p;break;}
 if(end<0||u16(v,end+4)!==0||u16(v,end+6)!==0||u16(v,end+8)!==u16(v,end+10))throw new Error('不支持分卷、加密或损坏的工作簿');
 const count=u16(v,end+10);let p=u32(v,end+16);if(count>512||count===65535||p+u32(v,end+12)!==end)throw new Error('压缩包条目过多或结构无效');const entries:ImportZipEntry[]=[];let total=0;
 for(let i=0;i<count;i++){
  if(u32(v,p)!==0x02014b50)throw new Error('压缩包目录损坏');const flags=u16(v,p+8),method=u16(v,p+10),crc=u32(v,p+16),compressedSize=u32(v,p+20),size=u32(v,p+24),nl=u16(v,p+28),el=u16(v,p+30),cl=u16(v,p+32),offset=u32(v,p+42);checked(v,p+46,nl+el+cl);
  let name='';for(let j=0;j<nl;j++){const c=bytes[p+46+j];if(c>127||c===0)throw new Error('工作簿内部路径无效');name+=String.fromCharCode(c);}
  if(!name||name.startsWith('/')||name.includes('\\')||name.includes(':')||name.split('/').includes('..')||entries.some((e:ImportZipEntry)=>e.name===name)||((u32(v,p+38)>>>16)&0xF000)===0xA000)throw new Error('工作簿包含不安全或重复路径');
  if(flags&1||![0,8].includes(method)||size===0xFFFFFFFF||compressedSize===0xFFFFFFFF)throw new Error('加密或特殊压缩工作簿暂不支持，请导出 CSV');
  total+=size;if(total>IMPORT_MAX_BYTES)throw new Error('账单解压后超过 20 MB');
  if(u32(v,offset)!==0x04034b50||u16(v,offset+8)!==method||u16(v,offset+6)!==flags)throw new Error('压缩包文件头不一致');const localNameLength=u16(v,offset+26),start=offset+30+localNameLength+u16(v,offset+28);checked(v,start,compressedSize);if(start+compressedSize>u32(v,end+16)||localNameLength!==nl)throw new Error('压缩包数据范围无效');for(let j=0;j<nl;j++)if(bytes[offset+30+j]!==bytes[p+46+j])throw new Error('压缩包路径不一致');
  entries.push({name:name,method:method,crc:crc,size:size,compressed:bytes.slice(start,start+compressedSize)});p+=46+nl+el+cl;
 }
 if(p!==end)throw new Error('压缩包目录长度无效');return entries;
}
export function importCRC32(bytes:Uint8Array):number{let crc=0xFFFFFFFF;for(const byte of bytes){crc^=byte;for(let n=0;n<8;n++)crc=(crc>>>1)^((crc&1)?0xEDB88320:0);}return (crc^0xFFFFFFFF)>>>0;}
function xmlSafe(xml:string):void{if(xml.length>IMPORT_MAX_BYTES||/<!DOCTYPE|<!ENTITY/i.test(xml))throw new Error('不支持含外部实体或过大的工作簿');}
function validXML(xml:string):void{
 xmlSafe(xml);const tags=/<(?:\?[\s\S]*?\?|!--[\s\S]*?--|!\[CDATA\[[\s\S]*?\]\]|\/?[A-Za-z_][\w:.-]*(?:[^>"']|"[^"]*"|'[^']*')*)>/g;const stack:string[]=[];let previous=0,roots=0;let match:RegExpExecArray|null;
 while((match=tags.exec(xml))!==null){if(xml.slice(previous,match.index).includes('<'))throw new Error('工作簿 XML 损坏');previous=tags.lastIndex;const tag=match[0];if(tag.startsWith('<?')||tag.startsWith('<!'))continue;const name=tag.match(/^<\/?([\w:.-]+)/);if(!name)throw new Error('工作簿 XML 无效');if(tag.startsWith('</')){if(stack.pop()!==name[1])throw new Error('工作簿 XML 标签不匹配');}else{if(!stack.length)roots++;if(!/\/\s*>$/.test(tag))stack.push(name[1]);}}
 if(stack.length||roots!==1||xml.slice(previous).includes('<'))throw new Error('工作簿 XML 不完整');
}
function xmlText(raw:string):string{const sections:string[]=[];return raw.replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g,(all:string,body:string):string=>{sections.push(body);return '\u0000'+(sections.length-1)+'\u0000';}).replace(/<[^>]*>/g,'').replace(/&#x([0-9a-f]+);|&#([0-9]+);|&(amp|lt|gt|quot|apos);/gi,(all:string,hex:string,dec:string,named:string):string=>{if(hex||dec){const n=parseInt(hex||dec,hex?16:10);if(!Number.isInteger(n)||n<0||n>0x10FFFF)throw new Error('XML 字符无效');return String.fromCodePoint(n);}return named==='amp'?'&':named==='lt'?'<':named==='gt'?'>':named==='quot'?'"':"'";}).replace(/\u0000(\d+)\u0000/g,(all:string,index:string):string=>sections[Number(index)]);}
function attribute(tag:string,name:string):string{const m=tag.match(new RegExp('(?:^|\\s)(?:[A-Za-z_][\\w.-]*:)?'+name+'\\s*=\\s*(["\'])(.*?)\\1'));return m?xmlText(m[2]):'';}
function column(ref:string):number{const m=ref.match(/^([A-Z]+)\d+$/);if(!m)return -1;let n=0;for(const c of m[1])n=n*26+c.charCodeAt(0)-64;return n-1;}
export function csvImportRows(rows:string[][]):string{return rows.map((r:string[])=>r.map((s:string)=>/[",\r\n]/.test(s)?'"'+s.replace(/"/g,'""')+'"':s).join(',')).join('\r\n');}
function numericMoney(text:string):string{
 // Workbook decimal text may contain only IEEE-754 representation noise; never round a real third decimal.
 if(!/^[+-]?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(text)||text.length>64)return text;const n=Number(text);if(!Number.isFinite(n)||Math.abs(n)>999999999.99)return text;const rounded=Math.round(n*100)/100;const tolerance=Math.min(Math.abs(n)*Number.EPSILON*4,0.000001);return Math.abs(n-rounded)<=tolerance?rounded.toFixed(2):text;
}
function normalizeSheet(rows:string[][],numericCells:string[],date1904:boolean):string{
 const header=rows.find((r:string[])=>{const m=inferImportColumns(r);return m['time']!==undefined&&(m['amount']!==undefined||m['income']!==undefined||m['expense']!==undefined);});if(!header)return csvImportRows(rows);const numericSet=new Set<string>(numericCells);const mapping=inferImportColumns(header);const moneyCols=['amount','income','expense'].filter((f:string)=>mapping[f]!==undefined).map((f:string)=>mapping[f]);const timeCols=header.map((s:string,i:number)=>inferImportColumns([s])['time']!==undefined?i:-1).filter((n:number)=>n>=0);
 rows.forEach((r:string[],ri:number)=>r.forEach((s:string,ci:number)=>{if(!numericSet.has(ri+':'+ci))return;if(ci===mapping['id']&&/^[+-]?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(s)&&(!Number.isSafeInteger(Number(s))||s.replace(/^[+-]/,'').split('.')[0].length>15)){r[ci]='[数值交易号可能已丢失精度，请核对原文件]';}if(moneyCols.includes(ci))r[ci]=numericMoney(s);if(ci===mapping['clock']&&/^\d+(?:\.\d+)?$/.test(s)&&Number(s)>=0&&Number(s)<1){const seconds=Math.round(Number(s)*86400);r[ci]=String(Math.floor(seconds/3600)).padStart(2,'0')+':'+String(Math.floor(seconds/60)%60).padStart(2,'0')+':'+String(seconds%60).padStart(2,'0');}else if(timeCols.includes(ci)&&/^\d+(?:\.\d+)?$/.test(s)&&Number(s)<=100000){const n=Number(s);const date=new Date(Date.UTC(date1904?1904:1899,date1904?0:11,date1904?1:30)+Math.round(n*86400)*1000);r[ci]=date.toISOString().slice(0,mapping['clock']!==undefined&&ci===mapping['time']?10:19).replace('T',' ');}}));return csvImportRows(rows);
}
function xlsxSheet(xml:string,shared:string[],date1904:boolean):string{
 validXML(xml);if(/<(?:\w+:)?f(?:\s|\/?>)/.test(xml))throw new Error('工作簿包含公式，请复制为纯值或导出 CSV');const rows:string[][]=[],numericCells:string[]=[];const rowRegex=/<(?:\w+:)?row\b[^>]*>([\s\S]*?)<\/(?:\w+:)?row>/g;let rm:RegExpExecArray|null;
 while((rm=rowRegex.exec(xml))!==null){const row:string[]=[];const cellRegex=/<(?:\w+:)?c\b([^>]*?)(?:\/>|>([\s\S]*?)<\/(?:\w+:)?c>)/g;let cm:RegExpExecArray|null;
  while((cm=cellRegex.exec(rm[1]))!==null){const col=column(attribute(cm[1],'r'));if(col<0||col>=256)throw new Error('工作簿列数过多或坐标无效');while(row.length<=col)row.push('');const type=attribute(cm[1],'t'),body=cm[2]||'';const val=body.match(/<(?:\w+:)?v\b[^>]*>([\s\S]*?)<\/(?:\w+:)?v>/);let value=val?xmlText(val[1]):'';
   if(type==='s'){const index=Number(value);if(!/^\d+$/.test(value)||index>=shared.length)throw new Error('工作簿共享字符串索引无效');value=shared[index];}
   else if(type==='inlineStr'){value='';const texts=body.match(/<(?:\w+:)?t(?:\s[^>]*)?>[\s\S]*?<\/(?:\w+:)?t>/g)||[];for(const t of texts)value+=xmlText(t);}
   else if(!type||type==='n')numericCells.push(rows.length+':'+col);else if(type==='e')value='[Excel 错误] '+value;
   row[col]=value;
  }rows.push(row);if(rows.length>100000)throw new Error('工作簿行数过多');
 }return normalizeSheet(rows,numericCells,date1904);
}
export function workbookXML(files:ImportXMLFile[]):string{
 const workbook=files.find((f:ImportXMLFile)=>f.name==='xl/workbook.xml');if(!workbook)throw new Error('压缩文件不是 XLSX 工作簿');validXML(workbook.text);const date1904=/<(?:\w+:)?workbookPr\b[^>]*\bdate1904\s*=\s*["'](?:1|true)["']/.test(workbook.text);const strings=files.find((f:ImportXMLFile)=>f.name==='xl/sharedStrings.xml');const shared:string[]=[];
 if(strings){validXML(strings.text);const si=/<(?:\w+:)?si\b[^>]*>([\s\S]*?)<\/(?:\w+:)?si>/g;let match:RegExpExecArray|null;while((match=si.exec(strings.text))!==null){let value='';for(const t of match[1].match(/<(?:\w+:)?t(?:\s[^>]*)?>[\s\S]*?<\/(?:\w+:)?t>/g)||[])value+=xmlText(t);shared.push(value);}}
 const xmlSheets=files.filter((f:ImportXMLFile)=>/^xl\/worksheets\/[^/]+\.xml$/.test(f.name));const rels=files.find((f:ImportXMLFile)=>f.name==='xl/_rels/workbook.xml.rels');const names:Record<string,string>={};
 if(rels){validXML(rels.text);const relation:Record<string,string>={};for(const tag of rels.text.match(/<(?:\w+:)?Relationship\b[^>]*\/?\>/g)||[]){const id=attribute(tag,'Id'),target=attribute(tag,'Target');if(attribute(tag,'TargetMode')==='External'||target.includes('..')||target.includes('\\'))throw new Error('工作簿关系无效');relation[id]=target.startsWith('/xl/')?target.slice(1):target.startsWith('xl/')?target:'xl/'+target;}
  for(const tag of workbook.text.match(/<(?:\w+:)?sheet\b[^>]*\/?\>/g)||[]){const name=attribute(tag,'name'),target=relation[attribute(tag,'id')];if(!target||names[target]!==undefined||!xmlSheets.some((f:ImportXMLFile)=>f.name===target))throw new Error('工作簿工作表关系缺失或重复');names[target]=name;}
 }
 if(xmlSheets.length>1&&xmlSheets.some((f:ImportXMLFile)=>names[f.name]===undefined))throw new Error('多工作表缺少名称关系，请分别导出 CSV');
 return combineBillSheets(xmlSheets.map((f:ImportXMLFile)=>({name:names[f.name]||'',text:xlsxSheet(f.text,shared,date1904)})));
}
interface NamedImportSheet {name:string;text:string;}
/** Known business sheet roles only. Unknown or debt sheets never masquerade as ordinary income. */
export function combineBillSheets(sheets:NamedImportSheet[]):string{
 if(sheets.length>64)throw new Error('工作表超过64张');const nonempty=sheets.filter((s:NamedImportSheet)=>!!s.text.trim());if(!nonempty.length)throw new Error('未找到单一账单工作表');
 const kinds:Record<string,string>={'支出':'EXPENSE','支出账单':'EXPENSE','收入':'INCOME','收入账单':'INCOME','转账':'TRANSFER','内部转账':'TRANSFER','转账还款':'TRANSFER','借贷':'UNSUPPORTED','借款':'UNSUPPORTED','应付款':'UNSUPPORTED','应收款':'UNSUPPORTED','余额变更':'UNSUPPORTED','负债变更':'UNSUPPORTED','债权变更':'UNSUPPORTED'};
 if(nonempty.length===1&&!kinds[nonempty[0].name])return nonempty[0].text;
 if(nonempty.some((s:NamedImportSheet)=>!kinds[s.name]&&!['收支账单','账单','收支明细','账单明细'].includes(s.name)))throw new Error('工作簿有多个账单表且业务类型不明确，请分别导出 CSV');
 const tables=nonempty.map((s:NamedImportSheet)=>inspectImport(s.text));const fields=IMPORT_FIELDS.filter((field:string)=>field==='direction'||tables.some((t)=>t.mapping[field]!==undefined));const rows:string[][]=[fields.map((f:string)=>IMPORT_FIELD_LABELS[IMPORT_FIELDS.indexOf(f)]).concat(['原工作表'])];
 tables.forEach((t,index:number)=>t.records.forEach((r:string[])=>rows.push(fields.map((f:string)=>{if(f==='direction'&&kinds[nonempty[index].name]==='UNSUPPORTED')return '暂不支持债权债务迁移';const value=t.mapping[f]===undefined?'':r[t.mapping[f]]||'';return f==='direction'&&!value?kinds[nonempty[index].name]||'':value;}).concat([nonempty[index].name]))));return csvImportRows(rows);
}
function selectBillSheet(sheets:string[]):string{return combineBillSheets(sheets.map((text:string)=>({name:'',text:text})));}
/** SpreadsheetML 2003 and HTML-table .xls exports; binary BIFF uses binaryXLS below. */
export function legacyTextWorkbook(text:string):string{
 xmlSafe(text);if(/\b(?:\w+:)?Formula\s*=|<(?:\w+:)?f(?:\s|>)/i.test(text))throw new Error('工作簿包含公式，请导出纯值 CSV');
 const xml=/<(?:\w+:)?Workbook\b/i.test(text);if(xml)validXML(text);const sheets=text.match(xml?/<(?:\w+:)?Worksheet\b[\s\S]*?<\/(?:\w+:)?Worksheet>/gi:/<table\b[\s\S]*?<\/table>/gi)||[];const outputs:NamedImportSheet[]=[];
 for(const sheet of sheets){const rows:string[][]=[],numericCells:string[]=[];const rowRegex=xml?/<(?:\w+:)?Row\b[^>]*>([\s\S]*?)<\/(?:\w+:)?Row>/gi:/<tr\b[^>]*>([\s\S]*?)<\/tr>/gi;let rm:RegExpExecArray|null;
  while((rm=rowRegex.exec(sheet))!==null){const row:string[]=[];const cellRegex=xml?/<(?:\w+:)?Cell\b([^>]*?)(?:\/>|>([\s\S]*?)<\/(?:\w+:)?Cell>)/gi:/<(?:td|th)\b([^>]*)>([\s\S]*?)<\/(?:td|th)>/gi;let cm:RegExpExecArray|null;while((cm=cellRegex.exec(rm[1]))!==null){const index=attribute(cm[1],'Index');const col=index?Number(index)-1:row.length;if(!Number.isInteger(col)||col<row.length||col>=256)throw new Error('旧式工作簿列坐标无效');while(row.length<col)row.push('');const body=cm[2]||'';if(xml&&/\b(?:\w+:)?Type=["']Number["']/.test(body))numericCells.push(rows.length+':'+col);row.push(xmlText(body.replace(/<br\s*\/?>/gi,'\n')).trim());}rows.push(row);if(rows.length>100000)throw new Error('工作簿行数过多');}outputs.push({name:xml?attribute((sheet.match(/^<[^>]*>/)||[''])[0],'Name'):'',text:normalizeSheet(rows,numericCells,false)});
 }return combineBillSheets(outputs);
}
/** PDFKit supplies native page text. Only actual tabular text is interpreted; unresolved lines remain preview errors. */
export function pdfBillText(pages:string[]):string{
 if(!pages.length||pages.every((s:string)=>!s.trim()))throw new Error('PDF 没有可读取文字，扫描件请先用截图识别或导出 CSV');const joined=pages.join('\n');try{inspectImport(joined);return joined;}catch{}
 const lines=joined.split(/\r?\n/).map((s:string)=>s.trim()).filter((s:string)=>!!s);
 const rows=lines.map((s:string)=>s.split(/\t+| {2,}/));const text=csvImportRows(rows);try{const found=inspectImport(text);if(found.mapping['time']!==undefined&&(found.mapping['amount']!==undefined||found.mapping['income']!==undefined||found.mapping['expense']!==undefined))return text;}catch{}
 // PDFKit normalizes repeated spaces on some devices. Rebuild only an identifiable column header;
 // date + clock is one cell, and ambiguous lines remain invalid preview rows for manual correction.
 for(let h=0;h<Math.min(lines.length,100);h++){
  const header=lines[h].split(/\s+/),mapping=inferImportColumns(header);
  if(header.length<3||mapping['time']===undefined||(mapping['amount']===undefined&&mapping['income']===undefined&&mapping['expense']===undefined))continue;
  const output:string[][]=[header];const free=Array.from(new Set(['merchant','goods','note','account','toAccount'].filter((f:string)=>mapping[f]!==undefined).map((f:string)=>mapping[f])));
  for(let i=h+1;i<lines.length;i++){
   if(lines[i].split(/\s+/).join(' ')===header.join(' '))continue;
   const cells=lines[i].split(/\s+/),at=mapping['time'];
   if(mapping['clock']===undefined&&/^20\d{2}[-/.]\d{1,2}[-/.]\d{1,2}$/.test(cells[at]||'')&&/^\d{1,2}[:：]\d{2}(?:[:：]\d{2})?$/.test(cells[at+1]||'')){cells[at]+=' '+cells[at+1];cells.splice(at+1,1);}
   if(cells.length>header.length&&free.length===1){const col=free[0],extra=cells.length-header.length;cells.splice(col,extra+1,cells.slice(col,col+extra+1).join(' '));}
   if(cells.length!==header.length){const unresolved=header.map(()=> '');unresolved[at]='待核对';unresolved[mapping['note']??mapping['merchant']??0]=lines[i];output.push(unresolved);}else output.push(cells);
  }
  if(output.length>1)return csvImportRows(output);
 }
 throw new Error('PDF 文字未保留可识别的表格列，请导出 CSV 或 XLSX；未导入任何记录');
}
interface CFBEntry {name:string;type:number;start:number;size:number;}
function cfbWorkbook(bytes:Uint8Array):Uint8Array{
 const v=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);const signature=[0xD0,0xCF,0x11,0xE0,0xA1,0xB1,0x1A,0xE1];if(!signature.every((b:number,i:number)=>bytes[i]===b)||u16(v,28)!==0xFFFE)throw new Error('XLS 文件头无效');const shift=u16(v,30),miniShift=u16(v,32);if(![9,12].includes(shift)||miniShift!==6)throw new Error('不支持此旧式 XLS 结构');const sectorSize=1<<shift,max=Math.floor(bytes.length/sectorSize)-1;
 const sector=(id:number):Uint8Array=>{if(!Number.isInteger(id)||id<0||id>=max)throw new Error('XLS 扇区越界');return new Uint8Array(bytes.slice((id+1)*sectorSize,(id+2)*sectorSize));};
 const fatIDs:number[]=[];for(let i=0;i<109;i++){const id=u32(v,76+4*i);if(id!==0xFFFFFFFF)fatIDs.push(id);}let dif=u32(v,68);const difCount=u32(v,72);if(difCount>max)throw new Error('XLS 目录过大');const seen:number[]=[];
 for(let i=0;i<difCount;i++){if(seen.includes(dif))throw new Error('XLS 目录循环');seen.push(dif);const data=sector(dif),dv=new DataView(data.buffer);for(let j=0;j<sectorSize/4-1;j++){const id=u32(dv,j*4);if(id!==0xFFFFFFFF)fatIDs.push(id);}dif=u32(dv,sectorSize-4);}
 if(fatIDs.length!==u32(v,44)||fatIDs.length>max)throw new Error('XLS 分配表无效');const fat:number[]=[];for(const id of fatIDs){const dv=new DataView(sector(id).buffer);for(let p=0;p<sectorSize;p+=4)fat.push(u32(dv,p));}
 const chain=(first:number,allocation:number[],unit:number,source:Uint8Array|undefined,limit:number):Uint8Array=>{
  const ids:number[]=[];const visited=new Set<number>();let id=first;while(id!==0xFFFFFFFE){if(id>=allocation.length||visited.has(id)||ids.length*unit>IMPORT_MAX_BYTES)throw new Error('XLS 数据链损坏');visited.add(id);ids.push(id);id=allocation[id];}
  if(limit>ids.length*unit||limit>IMPORT_MAX_BYTES)throw new Error('XLS 内容长度无效');const length=limit>=0?limit:ids.length*unit;if(length>IMPORT_MAX_BYTES)throw new Error('XLS 超过 20 MB');const out=new Uint8Array(length);let offset=0;
  for(const sid of ids){const block=source?source.slice(sid*unit,(sid+1)*unit):sector(sid);if(block.length!==unit)throw new Error('XLS 内容截断');const n=Math.min(unit,length-offset);if(n>0)out.set(block.slice(0,n),offset);offset+=n;if(offset>=length)break;}return out;
 };
 const directory=chain(u32(v,48),fat,sectorSize,undefined,-1),dv=new DataView(directory.buffer),entries:CFBEntry[]=[];
 for(let p=0;p+128<=directory.length;p+=128){const nl=u16(dv,p+64),type=directory[p+66];if(!type)continue;if(nl<2||nl>64||nl%2)throw new Error('XLS 目录名称无效');let name='';for(let i=0;i<nl-2;i+=2)name+=String.fromCharCode(u16(dv,p+i));const size=u32(dv,p+120);if(u32(dv,p+124)!==0||size>IMPORT_MAX_BYTES)throw new Error('XLS 数据流过大');entries.push({name:name,type:type,start:u32(dv,p+116),size:size});}
 const workbook=entries.find((e:CFBEntry)=>e.type===2&&['Workbook','Book'].includes(e.name));if(!workbook)throw new Error('XLS 不含工作簿或已加密');
 if(workbook.size>=u32(v,56))return chain(workbook.start,fat,sectorSize,undefined,workbook.size);
 const root=entries.find((e:CFBEntry)=>e.type===5);if(!root)throw new Error('XLS 缺少根目录');const mini=chain(root.start,fat,sectorSize,undefined,root.size),miniTable=chain(u32(v,60),fat,sectorSize,undefined,u32(v,64)*sectorSize),mv=new DataView(miniTable.buffer),miniFat:number[]=[];for(let p=0;p<miniTable.length;p+=4)miniFat.push(u32(mv,p));return chain(workbook.start,miniFat,64,mini,workbook.size);
}
class SSTReader{
 private chunk:number=0;private pos:number=0;private parts:Uint8Array[];
 constructor(parts:Uint8Array[]){this.parts=parts;}
 boundary():boolean{return this.pos>=this.parts[this.chunk].length;}
 next():void{this.chunk++;this.pos=0;if(this.chunk>=this.parts.length)throw new Error('XLS 共享字符串截断');}
 byte():number{if(this.boundary())this.next();return this.parts[this.chunk][this.pos++];}
 word():number{return this.byte()+this.byte()*256;}
 dword():number{return this.word()+this.word()*65536;}
 text():string{const length=this.word(),flags=this.byte(),runs=flags&8?this.word():0,ext=flags&4?this.dword():0;let wide=(flags&1)!==0,value='';if(length>32767||runs>32767||ext>IMPORT_MAX_BYTES)throw new Error('XLS 字符串过长');for(let i=0;i<length;i++){if(this.boundary()){this.next();wide=(this.byte()&1)!==0;}value+=String.fromCharCode(wide?this.word():this.byte());}for(let i=0;i<runs*4+ext;i++)this.byte();return value;}
}
function rkNumber(n:number):number{let value:number;if(n&2)value=n>>2;else{const bytes=new ArrayBuffer(8),v=new DataView(bytes);v.setUint32(4,n&0xFFFFFFFC,true);value=v.getFloat64(0,true);}return n&1?value/100:value;}
export function binaryXLS(bytes:Uint8Array):string{
 if(bytes.length>IMPORT_MAX_BYTES)throw new Error('账单超过 20 MB');const data=cfbWorkbook(bytes),v=new DataView(data.buffer);if(u16(v,0)!==0x809||u16(v,4)!==0x600)throw new Error('仅支持 Excel 97–2003 XLS，请将更早版本导出 CSV');const shared:string[]=[];const sheets:number[]=[];const sheetNames:string[]=[];let date1904=false;
 for(let p=0;p+4<=data.length;){const id=u16(v,p),length=u16(v,p+2),start=p+4;checked(v,start,length);if(id===0x2F)throw new Error('加密 XLS 请解密后导入');if(id===0x85&&length>=8&&data[start+5]===0){sheets.push(u32(v,start));const count=data[start+6],wide=data[start+7]===1;if(8+count*(wide?2:1)>length)throw new Error('XLS 工作表名称截断');let name='';for(let i=0;i<count;i++)name+=String.fromCharCode(wide?u16(v,start+8+i*2):data[start+8+i]);sheetNames.push(name);}if(id===0x22)date1904=u16(v,start)===1;
  if(id===0xFC){const parts:Uint8Array[]=[data.slice(start,start+length)];let next=start+length;while(next+4<=data.length&&u16(v,next)===0x3C){const n=u16(v,next+2);checked(v,next+4,n);parts.push(data.slice(next+4,next+4+n));next+=4+n;}const r=new SSTReader(parts);r.dword();const unique=r.dword();if(unique>200000)throw new Error('XLS 共享字符串过多');for(let i=0;i<unique;i++)shared.push(r.text());p=next;continue;}p=start+length;if(id===0x0A)break;
 }
 const output:NamedImportSheet[]=[];
 for(const offset of sheets){const rows:string[][]=[],numericCells:string[]=[];
  const put=(ri:number,ci:number,value:string,isNumeric:boolean):void=>{if(ri>=100000||ci>=256)throw new Error('XLS 行列过多');while(rows.length<=ri)rows.push([]);while(rows[ri].length<=ci)rows[ri].push('');rows[ri][ci]=value;if(isNumeric)numericCells.push(ri+':'+ci);};
  for(let p=offset;p+4<=data.length;){const id=u16(v,p),length=u16(v,p+2),start=p+4;checked(v,start,length);if(id===0x06||id===0x406)throw new Error('XLS 含公式，请导出纯值 CSV');if([0x203,0x27E,0xFD,0x204,0x205].includes(id)){
    const ri=u16(v,start),ci=u16(v,start+2);if(id===0x203){if(length<14)throw new Error('XLS 数字截断');put(ri,ci,String(v.getFloat64(start+6,true)),true);}else if(id===0x27E)put(ri,ci,String(rkNumber(u32(v,start+6))),true);else if(id===0xFD){const index=u32(v,start+6);if(index>=shared.length)throw new Error('XLS 共享字符串索引无效');put(ri,ci,shared[index],false);}else if(id===0x204){const reader=new SSTReader([data.slice(start+6,start+length)]);put(ri,ci,reader.text(),false);}else put(ri,ci,'[Excel 布尔或错误值]',false);
   }else if(id===0xBD){const ri=u16(v,start),first=u16(v,start+2),last=u16(v,start+length-2);if(last<first||(last-first+1)*6+6!==length)throw new Error('XLS 数字序列无效');for(let ci=first;ci<=last;ci++)put(ri,ci,String(rkNumber(u32(v,start+6+(ci-first)*6))),true);}
   p=start+length;if(id===0x0A)break;
  }output.push({name:sheetNames[output.length],text:normalizeSheet(rows,numericCells,date1904)});
 }return combineBillSheets(output);
}
