import { parseMoney, moneyText } from './Ledger';

export const PRIVACY_DELAYS:number[]=[0,30,60,300];

export function privacyDelay(value:number):number{
  return PRIVACY_DELAYS.includes(value)?value:0;
}

export interface BlindEntry {
  amount:string;
  direction:string;
  occurredAt:number;
  note:string;
}

// No storage, ledger or account access. Only a successful unlock can consume the entry.
export class PrivacyLock {
  private enabled:boolean=false;
  private locked:boolean=true;
  private backgroundAt:number=-1;
  private grace:number=0;
  private epoch:number=0;
  private pending?:BlindEntry;

  configure(enabled:boolean,seconds:number):void{
    this.enabled=enabled;
    this.grace=privacyDelay(seconds)*1000;
    this.lock();
  }
  lock():void{
    this.epoch++;
    this.locked=this.enabled;
    this.backgroundAt=-1;
  }
  blocked():boolean{return this.locked;}
  // The shield appears immediately, even if we can later resume during a grace period.
  hide(uptime:number):void{
    this.epoch++;
    if(this.enabled&&!this.locked){
      this.backgroundAt=Number.isFinite(uptime)&&uptime>=0?uptime:-1;
      this.locked=true;
    }
  }
  resume(uptime:number):void{
    if(this.enabled&&this.backgroundAt>=0&&uptime>=this.backgroundAt&&uptime-this.backgroundAt<this.grace){
      this.locked=false;
    }
    this.backgroundAt=-1;
  }
  ticket():number{return ++this.epoch;}
  current(ticket:number):boolean{return ticket===this.epoch;}
  authenticated(ticket:number,enabled:boolean,seconds:number):boolean{
    if(!this.current(ticket))return false;
    this.configure(enabled,seconds);
    this.locked=false;
    return true;
  }
  stage(amount:string,direction:string,note:string,at:number):boolean{
    if(!this.enabled||!this.locked||this.pending||!['EXPENSE','INCOME'].includes(direction)||
      !Number.isSafeInteger(at)||at<=0||note.length>100)return false;
    let value='';
    try{value=moneyText(parseMoney(amount));}catch{return false;}
    this.pending={amount:value,direction:direction,note:note.trim(),occurredAt:at};
    return true;
  }
  take():BlindEntry|undefined{
    if(this.locked)return undefined;
    const entry=this.pending;
    this.pending=undefined;
    return entry;
  }
}
