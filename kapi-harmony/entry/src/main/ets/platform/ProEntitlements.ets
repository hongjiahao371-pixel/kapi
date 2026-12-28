import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { verifyPro } from './ProLicense';
import { allowsFeature, requireFeature } from '../core/ProPolicy';
import { verifiedOrderCode } from './ProOrderActivation';

export class ProEntitlements {
  enabled:boolean=false;
  source:string='免费版';
  private prefs?:preferences.Preferences;
  async open(context:common.Context,namespace:string,hadLocalData:boolean):Promise<void>{
    this.prefs=await preferences.getPreferences(context,{name:'pro-'+namespace});
    if(!await this.prefs.has('policy-v1')){
      await this.prefs.put('legacy-gift',hadLocalData);await this.prefs.put('policy-v1',true);await this.prefs.flush();
    }
    if(await this.prefs.get('legacy-gift',false) as boolean){this.enabled=true;this.source='内测永久赠送';return;}
    const code=await this.prefs.get('license','') as string;
    try{if(code){await verifyPro(code);this.enabled=true;this.source='永久 Pro';}}catch{this.enabled=false;this.source='免费版';}
  }
  allows(feature:string):boolean{return allowsFeature(feature,this.enabled);}
  require(feature:string):void{requireFeature(feature,this.enabled);}
  async activatePaidOrder(response:string,expectedOrderID:string):Promise<void>{await this.activate(await verifiedOrderCode(response,expectedOrderID));}
  async activate(code:string):Promise<void>{
    await verifyPro(code);if(!this.prefs)throw new Error('权益尚未加载');
    await this.prefs.put('license',code.trim());await this.prefs.flush();this.enabled=true;this.source='永久 Pro';
  }
}
