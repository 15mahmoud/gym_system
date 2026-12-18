import {ChangeDetectorRef, Component, EventEmitter, Input, Output, inject} from '@angular/core';
import {Icon} from './icons';
import {translate} from './i18n';
import {Billing, Lang, Method, OfflineMethod, Period, PlatformApi, PlatformPlan, platformCurrency, platformDate, platformError} from './platform-api';
@Component({selector:'orbit-billing',imports:[Icon],templateUrl:'./billing.html'})
export class BillingPage {
 @Input({required:true}) lang:Lang='ar';
 @Output() changed=new EventEmitter<Billing>();
 private api=inject(PlatformApi);
 private cdr=inject(ChangeDetectorRef);
 t=(key:string)=>translate(this.lang,key);
 money=(value:number|null|undefined)=>platformCurrency(this.lang,value);
 date=(value:string|null|undefined)=>platformDate(this.lang,value);
 billing:Billing|null=null; plans:PlatformPlan[]=[];
 period:Period='MONTHLY'; loading=true; error=''; first=true;
 name(p:PlatformPlan){return this.lang==='ar'?p.nameAr:p.nameEn;}
 methodLabel(m:Method|OfflineMethod){return this.t(m==='CARD'?'platformCard':m==='WALLET'?'platformWallet':m);}
 constructor(){void this.load();}
 async load(){
  this.loading=true;this.error='';this.cdr.markForCheck();
  try{
   const [billing,plans]=await Promise.all([this.api.get<Billing>('/platform/billing'),this.api.get<PlatformPlan[]>('/platform/plans')]);
   this.billing=billing;this.plans=plans;
   if(this.first){this.period=billing.period??'MONTHLY';this.first=false;}
   this.changed.emit(billing);
  }catch(e){this.error=platformError(e);}
  finally{this.loading=false;this.cdr.markForCheck();}
 }
}
