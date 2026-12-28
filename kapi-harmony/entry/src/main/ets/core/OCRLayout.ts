/** Geometry shared by system OCR and regression fixtures; no image or text leaves the device. */
export interface OCRLine { text:string; left:number; top:number; width:number; height:number; }
export interface OCRRegion { x:number; y:number; width:number; height:number; scale:number; }
export function planOCRRegions(width:number,height:number):OCRRegion[] {
  if(!Number.isInteger(width)||!Number.isInteger(height)||width<101||height<101||width*height>40000000)
    throw new Error('图片尺寸不合适，请选择清晰截图或裁剪账单后再试');
  const scale=Math.min(1,1280/width);
  const tile=Math.min(height,Math.floor(2600/scale));
  const overlap=Math.ceil(180/scale);
  const regions:OCRRegion[]=[];
  for(let y=0;y<height;){
    regions.push({x:0,y:y,width:width,height:Math.min(tile,height-y),scale:scale});
    if(y+tile>=height)break;
    y+=tile-overlap;
    if(regions.length>=8)throw new Error('长图内容过多，请分段选择账单，避免漏识别');
  }
  return regions;
}
export function orderOCRLines(input:OCRLine[]):string {
  const lines=input.filter((l:OCRLine)=>!!l.text.trim()&&l.height>0&&l.width>0)
    .slice().sort((a:OCRLine,b:OCRLine)=>a.top-b.top||a.left-b.left);
  const unique:OCRLine[]=[];
  for(const line of lines){
    // Only suppress the same text at the same position in overlapping image tiles.
    // The same amount at a different position may be a genuinely different amount.
    if(!unique.some((v:OCRLine)=>v.text.trim()===line.text.trim()&&Math.abs(v.left-line.left)<8&&
      Math.abs((v.top+v.height/2)-(line.top+line.height/2))<Math.min(v.height,line.height)*0.55))unique.push(line);
  }
  const rows:OCRLine[][]=[];
  for(const line of unique){
    const row=rows.find((items:OCRLine[])=>items.some((v:OCRLine)=>
      Math.abs((v.top+v.height/2)-(line.top+line.height/2))<Math.min(v.height,line.height)*0.45));
    if(row)row.push(line);else rows.push([line]);
  }
  return rows.map((row:OCRLine[])=>row.sort((a:OCRLine,b:OCRLine)=>a.left-b.left)
    .map((l:OCRLine)=>l.text.trim()).join(' ')).join('\n');
}
