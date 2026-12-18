import {ChangeDetectorRef, Component, EventEmitter, inject, Input, OnChanges, OnDestroy, OnInit, Output} from '@angular/core';
import {HttpErrorResponse} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {Icon} from './icons';
import {MemberNotifications} from './member-notifications';
import {translate} from './i18n';
import {Lang, PlatformApi, platformCurrency, platformDate, platformError} from './platform-api';
import {CheckInCode, JoinReceipt, MemberClass, MemberMethod, MemberPurchase, MemberSession, MemberSubscription, PublicMemberGym} from './member-models';
type MemberTab='memberMy'|'memberPlans'|'memberClassNav'|'memberNotifications'|'memberQrPass';
type AuthMode='login'|'register'|'recover';
@Component({selector:'orbit-member-portal',imports:[FormsModule,Icon,MemberNotifications],templateUrl:'./member-portal.html'})
export class MemberPortal implements OnInit, OnChanges, OnDestroy {
 @Input({required:true}) lang:Lang='ar';
 @Input({required:true}) slug='';
 @Input() recoveryToken='';
 @Output() recoveryUsed=new EventEmitter<void>();
 @Output() changeLanguage=new EventEmitter<void>();
 private api=inject(PlatformApi); private cdr=inject(ChangeDetectorRef);
 private render(){this.cdr.markForCheck();}
 t=(key:string)=>translate(this.lang,key);
 money=(value:number)=>platformCurrency(this.lang,value);
 date=(value:string|null)=>platformDate(this.lang,value);
 fmt=(value:number)=>new Intl.NumberFormat(this.lang==='ar'?'ar-EG':'en-GB').format(value);
 private authPath(){return '/member/gyms/'+encodeURIComponent(this.slug)+'/auth';}
 gym:PublicMemberGym|null=null;
 member:MemberSession|null=null;
 authMode:AuthMode='login';
 phone=''; name=''; password=''; confirmation=''; reviewCode=''; authNotice='';
 qr=''; qrExpires=false; qrError=''; qrBusy=false;
 private qrTimer?:ReturnType<typeof setTimeout>;private qrGeneration=0;private destroyed=false;

 error=''; authError=''; dataError=''; formError=''; notice='';
 booting=true; busy=false; loading=false; classBusy:number|null=null;
 tab:MemberTab='memberMy';
 get tabs():MemberTab[]{return ['memberMy','memberQrPass','memberPlans',...(this.gym?.bookingsEnabled===false?[]:['memberClassNav' as const]),'memberNotifications'];}
 get membershipNotice(){return this.pendingPurchase?'memberRenewalPending':this.memberships.some(row=>row.status==='ACTIVE')?'memberActivePass':this.memberships.some(row=>row.status==='EXPIRED')?'memberExpiredPass':null;}

 memberships:MemberSubscription[]=[]; requests:MemberPurchase[]=[]; classes:MemberClass[]=[];
 chosenPlan:number|null=null; method:MemberMethod='CASH'; reference='';
 ngOnChanges(){
  if(this.recoveryToken&&this.authMode!=='recover'){this.clearMember();this.authMode='recover';this.authError='';}
 }
 ngOnInit(){void this.start();}
 ngOnDestroy(){this.destroyed=true;this.clearQr();this.password='';this.confirmation='';this.recoveryToken='';this.reviewCode='';}
 get active(){return this.member?.linkStatus==='ACTIVE';}
 get pendingPurchase(){return this.requests.some(r=>r.status==='PENDING');}
 get plan(){return this.gym?.plans.find(x=>x.id===this.chosenPlan);}
 async start(){
   this.booting=true;this.error='';this.render();
   try{
    this.gym=await this.api.get<PublicMemberGym>('/member/gyms/'+encodeURIComponent(this.slug));
    if(this.chosenPlan===null)this.chosenPlan=this.gym.plans[0]?.id??null;
    if(this.authMode!=='recover')await this.getSession();
   }catch(e){this.error=platformError(e);}
   finally{this.booting=false;this.render();}
 }
 private async getSession(){
  try{const data=await this.api.get<MemberSession>('/member/auth/me');this.member=data.gymSlug===this.slug?data:null;}
  catch(e){if(e instanceof HttpErrorResponse&&e.status===401)this.clearMember();else throw e;}
  if(this.active)await this.load();
 }
 async recheck(){
  this.busy=true;this.dataError='';this.render();
  try{await this.getSession();}
  catch(e){this.dataError=platformError(e);}
  finally{this.busy=false;this.render();}
 }
 switchTab(tab:MemberTab){this.clearQr();this.tab=tab;this.formError='';this.notice='';if(tab==='memberQrPass')void this.refreshQr();}
 switchAuth(mode:AuthMode){this.authMode=mode;this.password='';this.confirmation='';this.authError='';this.authNotice='';this.reviewCode='';if(mode!=='recover')this.forgetRecovery();}
 private forgetRecovery(){this.recoveryToken='';this.recoveryUsed.emit();}
 private digits(value:string){return value.replace(/[٠-٩۰-۹]/g,ch=>String(ch.charCodeAt(0)-(ch.charCodeAt(0)>=0x6F0?0x6F0:0x660)));}
 async authenticate(){
  if(this.busy||!this.gym?.passwordEnrollment)return;
  this.authError='';this.authNotice='';
  if(this.authMode!=='login'){
   if(this.password!==this.confirmation){this.authError='memberPasswordsMismatch';return;}
   if(this.password.length<12||new TextEncoder().encode(this.password).length>72){this.authError='memberPasswordRules';return;}
  }
  this.busy=true;this.render();
  try{
   await this.api.csrf();
   const phone=this.digits(this.phone.trim());
   if(this.authMode==='register'){
    const result=await this.api.post<JoinReceipt>(this.authPath()+'/register',{name:this.name.trim(),phone,password:this.password});
    this.reviewCode=result.reviewCode;
    this.authNotice='memberRequestSubmitted';
    this.authMode='login';
   }else if(this.authMode==='recover'){
    await this.api.post(this.authPath()+'/recover',{token:this.recoveryToken,password:this.password});
    this.forgetRecovery();
    this.authMode='login';this.authNotice='memberRecoveryComplete';
   }else{
    this.member=await this.api.post<MemberSession>(this.authPath()+'/login',{phone,password:this.password});
    await this.api.csrf();this.name='';this.phone='';this.tab='memberMy';
    if(this.active){this.reviewCode='';await this.load();}
   }
  }catch(e){const code=platformError(e);this.authError=code==='UNAUTHENTICATED'?'MEMBER_INVALID_CREDENTIALS':code;}
  finally{this.password='';this.confirmation='';this.busy=false;this.render();}
 }
 private clearMember(){this.member=null;this.name='';this.phone='';this.password='';this.confirmation='';this.reviewCode='';this.authNotice='';this.memberships=[];this.requests=[];this.classes=[];this.reference='';this.formError='';this.dataError='';this.notice='';this.tab='memberMy';this.clearQr();}
 private clearQr(){++this.qrGeneration;clearTimeout(this.qrTimer);this.qr='';this.qrBusy=false;this.qrError='';this.qrExpires=false;}
 async refreshQr(){
  if(!this.active||this.tab!=='memberQrPass'||this.qrBusy||this.destroyed)return;
  const turn=++this.qrGeneration;clearTimeout(this.qrTimer);this.qrBusy=true;this.qr='';this.qrError='';this.qrExpires=false;this.render();
  try{
   await this.api.csrf();
   const qr=await this.api.post<CheckInCode>('/member/check-in-code');
   const encoded=await (await import('qrcode')).default.toDataURL(qr.token,{width:304,margin:4,errorCorrectionLevel:'M'});
   if(turn!==this.qrGeneration||this.destroyed)return;
   const expiry=Date.parse(qr.expiresAt)-Date.now();
   if(!Number.isFinite(expiry)||expiry<=0){this.qrExpires=true;return;}
   this.qr=encoded;
   this.qrTimer=setTimeout(()=>{this.qr='';this.qrExpires=true;this.render();},Math.min(expiry,120000));
  }catch(e){if(turn===this.qrGeneration)this.qrError=platformError(e);}
  finally{if(turn===this.qrGeneration){this.qrBusy=false;this.render();}}
 }
 async logout(){
  this.busy=true;this.dataError='';this.render();
  try{await this.api.csrf();await this.api.post('/member/auth/logout');this.clearMember();}
  catch(e){if(e instanceof HttpErrorResponse&&e.status===401)this.clearMember();else this.dataError=platformError(e);}
  finally{this.busy=false;this.render();}
 }
 async load(){
  if(!this.active)return;this.loading=true;this.dataError='';this.render();
  try{
   const [memberships,requests,classes]=await Promise.all([this.api.get<MemberSubscription[]>('/member/memberships'),this.api.get<MemberPurchase[]>('/member/requests'),this.gym?.bookingsEnabled===false?Promise.resolve([] as MemberClass[]):this.api.get<MemberClass[]>('/member/classes')]);
   this.memberships=memberships;this.requests=requests;this.classes=classes;
  }catch(e){if(e instanceof HttpErrorResponse&&e.status===401){this.clearMember();this.authError='UNAUTHENTICATED';}else this.dataError=platformError(e);}
  finally{this.loading=false;this.render();}
 }
 async purchase(){
  if(!this.active||this.busy||!this.plan||this.pendingPurchase)return;
  this.busy=true;this.notice='';this.formError='';this.render();
  try{
   await this.api.csrf();
   await this.api.post('/member/requests',{planId:this.plan.id,method:this.method,...(this.method==='VODAFONE_CASH'&&this.reference.trim()?{reference:this.reference.trim()}:{})});
   this.reference='';this.notice='memberRequestSent';await this.load();
  }catch(e){this.formError=platformError(e);}
  finally{this.busy=false;this.render();}
 }
 async booking(c:MemberClass){
  if(!this.active||this.classBusy!==null)return;
  this.classBusy=c.id;this.notice='';this.formError='';this.render();
  try{
   await this.api.csrf();
   const path='/member/classes/'+c.id+'/bookings';
   if(c.myBookingId)await this.api.delete(path+'/'+c.myBookingId);
   else await this.api.post(path);
   this.notice=c.myBookingId?'memberBookingRemoved':'memberBookingAdded';
   await this.load();
  }catch(e){
   const code=platformError(e);
   if(['CLASS_FULL','CLASS_CLOSED','ALREADY_BOOKED'].includes(code))await this.load();
   this.formError=code==='NO_ACTIVE_MEMBERSHIP'?'memberClassMembershipRequired':code;
  }
  finally{this.classBusy=null;this.render();}
 }
 async refreshClasses(){this.formError='';this.notice='';await this.load();}
 time(value:string){
  const naive=!/(?:Z|[+-]\d{2}:\d{2})$/.test(value);
  const d=new Date(naive?value+'Z':value);
  return isNaN(d.valueOf())?'—':new Intl.DateTimeFormat(this.lang==='ar'?'ar-EG':'en-GB',{dateStyle:'medium',timeStyle:'short',timeZone:naive?'UTC':'Africa/Cairo'}).format(d);
 }
}
