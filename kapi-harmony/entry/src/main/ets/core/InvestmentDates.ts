export function chinaDay(at:number=Date.now()):string {if(!Number.isSafeInteger(at)||!Number.isFinite(new Date(at).getTime()))throw new Error('日期无效');return new Date(at+8*3600000).toISOString().slice(0,10);}
export function dayTime(raw:string):number {if(!/^(?:19|20|21)\d{2}-\d{2}-\d{2}$/.test(raw))throw new Error('日期请填写 YYYY-MM-DD');const at=Date.parse(raw+'T00:00:00+08:00');if(!Number.isFinite(at)||chinaDay(at)!==raw||Number(raw.slice(0,4))>2100)throw new Error('日期无效');return at;}
export function plusDays(raw:string,n:number):string {return chinaDay(dayTime(raw)+n*86400000);}
