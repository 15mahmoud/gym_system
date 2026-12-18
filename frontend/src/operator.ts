import {ChangeDetectorRef, Component, ElementRef, EventEmitter, Input, Output, ViewChild, inject} from '@angular/core';
import {HttpErrorResponse} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {Icon} from './icons';
import {translate} from './i18n';
import {Lang, Method, OfflineMethod, Period, Operator, OperatorStats, PlatformApi, PlatformGym, PlatformPayment, PlatformPlan, platformCurrency, platformDate, platformError} from './platform-api';
type OpPage='opOverview'|'opGyms'|'opPlans'|'opTransfers';
type GymDraft={gymName:string;gymSlug:string;username:string;displayName:string;password:string};
type Manual={gymSlug:string;planId:number|null;period:Period;method:OfflineMethod;reference:string;requestId:string};
type PlanDraft=Omit<PlatformPlan,'id'>;
type ConfirmDialog={title:string;description:string;run:()=>Promise<unknown>};
@Component({selector:'orbit-operator',imports:[FormsModule,Icon],templateUrl:'./operator.html'})
export class OperatorConsole {
 @Input({required:true}) lang:Lang='ar';
 @Input() mfaRequired=false;
 totp='';
 @Output() changeLanguage=new EventEmitter<void>();
 @ViewChild('modal') modal?:ElementRef<HTMLDialogElement>;
 private api=inject(PlatformApi); private cdr=inject(ChangeDetectorRef);
 private render(){this.cdr.markForCheck();}
 t=(key:string)=>translate(this.lang,key);
 money=(value:number|null|undefined)=>platformCurrency(this.lang,value);
 date=(value:string|null|undefined)=>platformDate(this.lang,value);
 fmt=(value:number|undefined)=>value===undefined?'—':new Intl.NumberFormat(this.lang==='ar'?'ar-EG':'en-GB').format(value);
 user:Operator|null=null; booting=true; busy=false; loading=false;
 username=''; password=''; authError=''; error=''; dialogError=''; feedback=''; flash=0;
 page:OpPage='opOverview'; menuOpen=false;
 tabs:{id:OpPage;icon:string;subtitle:string}[]=[{id:'opOverview',icon:'overview',subtitle:'opsDashboardLead'},{id:'opGyms',icon:'members',subtitle:'opsGymsLead'},{id:'opPlans',icon:'plans',subtitle:'opsPlansLead'},{id:'opTransfers',icon:'finance',subtitle:'opsTransfersLead'}];
 get sub(){return this.tabs.find(x=>x.id===this.page)?.subtitle??'opsDashboardLead';}
 stats:OperatorStats|null=null; gyms:PlatformGym[]=[]; plans:PlatformPlan[]=[]; payments:PlatformPayment[]=[];
 gymSearch=''; gymFilter:'current'|'archived'|'all'='current'; transferFilter='pending';
 get filteredGyms(){const q=this.gymSearch.trim().toLowerCase();return this.gyms.filter(x=>(this.gymFilter==='all'||!!x.archived===(this.gymFilter==='archived'))&&(x.gymName.toLowerCase().includes(q)||x.gymSlug.toLowerCase().includes(q)));}
 get pending(){return this.payments.filter(p=>p.status==='PENDING'&&p.method==='BANK_TRANSFER');}
 get visiblePayments(){return this.transferFilter==='pending'?this.pending:this.payments;}
 manual:Manual|null=null; gymDraft:GymDraft|null=null;
 gymRename:{slug:string;name:string}|null=null;
 gymArchive:{gym:PlatformGym;reason:string}|null=null;
 get payableGyms(){return this.gyms.filter(g=>!g.archived);}

 get availablePlans(){return this.plans.filter(p=>p.active);}
 get manualAmount(){const selection=this.plans.find(p=>p.id===this.manual?.planId);return selection?(this.manual?.period==='YEARLY'?selection.yearlyPrice:selection.monthlyPrice):null;}
 draft:PlanDraft|null=null; editingId:number|null=null; confirm:ConfirmDialog|null=null;
 constructor(){void this.boot();}
 methodLabel(method:Method|OfflineMethod){return this.t(method==='CARD'?'platformCard':method==='WALLET'?'platformWallet':method);}
 async boot(){
  this.booting=true;this.render();
  try{
   this.user=await this.api.get<Operator>('/platform/auth/me');void this.load();
  }catch(e){if(!(e instanceof HttpErrorResponse&&e.status===401))this.authError=platformError(e);}
  finally{this.booting=false;this.render();}
 }
 async login(){
  if(this.busy)return;this.busy=true;this.authError='';
  try{
   await this.api.csrf();
   const user=await this.api.post<Operator>('/platform/auth/login',{username:this.username.trim(),password:this.password,...(this.totp.trim()?{totp:this.totp.trim()}: {})});
   await this.api.csrf();this.user=user;this.password='';this.totp='';this.page='opOverview';void this.load();
  }catch(e){this.authError=platformError(e)==='UNAUTHENTICATED'?'INVALID_CREDENTIALS':platformError(e);if(this.authError==='MFA_REQUIRED')this.mfaRequired=true;}
  finally{this.busy=false;this.render();}
 }
 async logout(){
  try{await this.api.csrf();await this.api.post('/platform/auth/logout');this.clear();}
  catch(e){if(e instanceof HttpErrorResponse&&e.status===401)this.clear();else this.show(platformError(e));}
  finally{this.render();}
 }
 private clear(){this.user=null;this.authError='';this.password='';this.totp='';this.stats=null;this.gyms=[];this.plans=[];this.payments=[];this.clearDialog();}
 async load(){
  if(!this.user)return;this.loading=true;this.error='';this.render();
  try{
   const [stats,gyms,plans,payments]=await Promise.all([this.api.get<OperatorStats>('/platform/admin/dashboard'),this.api.get<PlatformGym[]>('/platform/admin/gyms'),this.api.get<PlatformPlan[]>('/platform/admin/plans'),this.api.get<PlatformPayment[]>('/platform/admin/payments')]);
   if(this.user){this.stats=stats;this.gyms=gyms;this.plans=plans;this.payments=payments;}
  }catch(e){
   if(e instanceof HttpErrorResponse&&e.status===401){this.clear();this.authError='OPERATOR_UNAUTHENTICATED';}
   else this.error=platformError(e);
  }finally{this.loading=false;this.render();}
 }
 switchPage(page:OpPage){this.page=page;this.menuOpen=false;}
 openDialog(){this.dialogError='';this.render();requestAnimationFrame(()=>this.modal?.nativeElement.showModal());}
 clearDialog(){this.modal?.nativeElement.close();this.confirm=null;this.draft=null;this.manual=null;this.gymDraft=null;this.gymRename=null;this.gymArchive=null;this.dialogError='';this.render();}
 edit(p?:PlatformPlan){
  this.gymDraft=null;this.manual=null;this.editingId=p?.id??null;this.draft=p?{nameAr:p.nameAr,nameEn:p.nameEn,descriptionAr:p.descriptionAr,descriptionEn:p.descriptionEn,monthlyPrice:p.monthlyPrice,yearlyPrice:p.yearlyPrice,active:p.active}:{nameAr:'',nameEn:'',descriptionAr:'',descriptionEn:'',monthlyPrice:0,yearlyPrice:0,active:true};
  this.confirm=null;this.openDialog();
 }
 renameGym(gym:PlatformGym){
  this.gymRename={slug:gym.gymSlug,name:gym.gymName};this.openDialog();
 }
 archiveGym(gym:PlatformGym){
  this.gymArchive={gym,reason:''};this.openDialog();
 }
 changeGym(gym:PlatformGym){
  if(gym.archived)return;
  this.gymDraft=null;this.manual=null;const action=gym.suspended?'restore':'suspend';this.draft=null;
  this.confirm={title:gym.suspended?'restoreAccess':'suspend',description:gym.suspended?'restoreCopy':'suspendCopy',run:()=>this.api.post('/platform/admin/gyms/'+encodeURIComponent(gym.gymSlug)+'/'+action)};
  this.openDialog();
 }
 review(p:PlatformPayment,action:'approve'|'reject'){
  if(p.status!=='PENDING'||p.method!=='BANK_TRANSFER')return;
  this.gymDraft=null;this.manual=null;this.draft=null;this.confirm={title:action,description:action==='approve'?'approveCopy':'rejectCopy',run:()=>this.api.post('/platform/admin/payments/'+p.id+'/'+action)};
  this.openDialog();
 }
 startManual(gym?:PlatformGym){
  if(gym?.archived)return;
  this.gymDraft=null;this.draft=null;this.confirm=null;
  this.manual={gymSlug:gym?.gymSlug??'',planId:this.availablePlans[0]?.id??null,period:'MONTHLY',method:'CASH',reference:'',requestId:crypto.randomUUID()};
  this.openDialog();
 }
 createGym(){
  this.draft=null;this.manual=null;this.confirm=null;
  this.gymDraft={gymName:'',gymSlug:'',username:'',displayName:'',password:''};
  this.openDialog();
 }
 resetManualRequest(){if(this.manual){this.manual.requestId=crypto.randomUUID();this.dialogError='';}}
 private show(key:string){this.feedback=key;this.render();const id=++this.flash;setTimeout(()=>{if(id===this.flash){this.feedback='';this.render();}},4000);}
 async save(){
   if(this.busy)return;this.busy=true;this.dialogError='';this.render();
   try{
    await this.api.csrf();
    if(this.gymRename){
     await this.api.put('/platform/admin/gyms/'+encodeURIComponent(this.gymRename.slug),{name:this.gymRename.name.trim()});
    }else if(this.gymArchive){
     const {gym,reason}=this.gymArchive;
     await this.api.post('/platform/admin/gyms/'+encodeURIComponent(gym.gymSlug)+'/'+(gym.archived?'unarchive':'archive'),{reason:reason.trim()});
    }else if(this.gymDraft){
     const x=this.gymDraft;
     await this.api.post('/platform/admin/gyms',{gymName:x.gymName.trim(),gymSlug:x.gymSlug.trim().toLowerCase(),username:x.username.trim(),displayName:x.displayName.trim(),password:x.password});
    }else if(this.draft){
     const payload={...this.draft,monthlyPrice:Number(this.draft.monthlyPrice),yearlyPrice:Number(this.draft.yearlyPrice)};
     if(this.editingId)await this.api.put('/platform/admin/plans/'+this.editingId,payload);
     else await this.api.post('/platform/admin/plans',payload);
    }else if(this.manual){
     const {gymSlug,planId,period,method,reference,requestId}=this.manual;
     await this.api.post('/platform/admin/payments/manual',{gymSlug,planId,period,method,requestId,...(reference.trim()?{reference:reference.trim()}:{})});
    }else if(this.confirm)await this.confirm.run();
    this.clearDialog();this.show('saved');await this.load();
   }catch(e){this.dialogError=platformError(e);}
   finally{this.busy=false;this.render();}
 }
}
