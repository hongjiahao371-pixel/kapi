import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { util } from '@kit.ArkTS';
import { fileIo } from '@kit.CoreFileKit';
import { Ledger, LedgerState } from '../core/Ledger';
import { starterCategoryPaths } from '../core/CategoryBrowser';
import { Connection } from './NASClient';
interface StoredBook { schema:number; ledger:LedgerState; connection?:Connection; }

// Snapshots are immutable files; Preferences only stores two small file-name pointers.
export class LedgerStore {
  ledger:Ledger = new Ledger('harmony-'+util.generateRandomUUID(true),()=>util.generateRandomUUID(true));
  connection:Connection|undefined=undefined;
  ready:boolean=false;
  existedBeforeOpen:boolean=false;
  private prefs?:preferences.Preferences;
  private dir:string='';
  private busy:boolean=false;
  private head:string='';
  private previous:string='';
  private namespace:string;
  private seedOnCreate:boolean;
  get storageNamespace():string{return this.namespace;}
  constructor(namespace:string='ledger-v1',seedOnCreate:boolean=true){
    if(!/^[A-Za-z0-9_-]{1,80}$/.test(namespace))throw new Error('账本存储名称无效');
    this.namespace=namespace;
    this.seedOnCreate=seedOnCreate;
  }
  private validName(name:string):boolean {return /^book-[0-9a-f-]+\.json$/i.test(name);}
  async open(context:common.Context):Promise<void>{
    this.dir=context.filesDir+'/'+this.namespace;
    if(!(await fileIo.access(this.dir)))await fileIo.mkdir(this.dir,true);
    this.prefs=await preferences.getPreferences(context,{name:this.namespace+'_index'});
    this.head=await this.prefs.get('head','') as string;
    this.previous=await this.prefs.get('previous','') as string;
    this.existedBeforeOpen=!!this.head;
    if(this.head){
      if(!this.validName(this.head))throw new Error('账本索引损坏，原文件保留');
      const book=JSON.parse(await fileIo.readText(this.dir+'/'+this.head)) as StoredBook;
      if(book.schema!==1)throw new Error('账本版本无法读取，原文件保留');
      this.ledger=new Ledger('',()=>util.generateRandomUUID(true),book.ledger);
      this.connection=book.connection;
    }else{
      const existing=await fileIo.listFile(this.dir);
      if(existing.some((name:string)=>this.validName(name)))throw new Error('发现已有账本但索引缺失，已保留文件，请先恢复');
      if(this.seedOnCreate)this.ledger.seed(starterCategoryPaths('EXPENSE'),starterCategoryPaths('INCOME'));
      await this.persist(this.ledger);
    }
    this.ready=true;
  }
  private async persist(candidate:Ledger,connection?:Connection):Promise<void>{
    if(!this.prefs||!this.dir)throw new Error('账本尚未加载');
    const name='book-'+util.generateRandomUUID(true)+'.json';
    const target=this.dir+'/'+name;
    const temporary=target+'.tmp';
    const book:StoredBook={schema:1,ledger:candidate.state,connection:connection||this.connection};
    const text=JSON.stringify(book);
    const bytes=new util.TextEncoder().encodeInto(text);
    const file=await fileIo.open(temporary,fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.CREATE|fileIo.OpenMode.TRUNC);
    try{
      const written=await fileIo.write(file.fd,text);
      if(written!==bytes.length)throw new Error('账本没有完整写入，请检查可用空间');
      await fileIo.fsync(file.fd);
    }finally{await fileIo.close(file);}
    await fileIo.rename(temporary,target);
    const oldHead=this.head;const oldPrevious=this.previous;
    await this.prefs.put('previous',oldHead);
    await this.prefs.put('head',name);
    try{await this.prefs.flush();}
    catch(e){await this.prefs.put('head',oldHead);await this.prefs.put('previous',oldPrevious);throw new Error((e as Error).message||'保存失败，原账本保留');}
    this.head=name;this.previous=oldHead;
    this.ledger=candidate;if(connection)this.connection=connection;
    if(oldPrevious&&this.validName(oldPrevious))try{await fileIo.unlink(this.dir+'/'+oldPrevious);}catch{}
  }
  async update(action:(candidate:Ledger)=>void,connection?:Connection):Promise<void>{
    if(!this.ready)throw new Error('账本尚未加载完成');
    if(this.busy)throw new Error('正在保存，请稍后');
    this.busy=true;
    try{const candidate=this.ledger.clone();action(candidate);await this.persist(candidate,connection);}
    finally{this.busy=false;}
  }
}
