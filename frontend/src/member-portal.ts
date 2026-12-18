import {ChangeDetectorRef, Component, EventEmitter, inject, Input, OnInit, Output} from '@angular/core';
import {HttpErrorResponse} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {Icon} from './icons';
import {MemberNotifications} from './member-notifications';
import {translate} from './i18n';
import {Lang, PlatformApi, platformCurrency, platformDate, platformError} from './platform-api';
import {Challenge, MemberClass, MemberMethod, MemberPurchase, MemberSession, MemberSubscription, PublicMemberGym} from './member-models';
type MemberTab='memberMy'|'memberPlans'|'memberClassNav'|'memberNotifications';
@Component({selector:'orbit-member-portal',imports:[FormsModule,Icon,MemberNotifications],templateUrl:'./member-portal.html'})
export class MemberPortal implements OnInit {
 @Input({required:true}) lang:Lang='ar';
 @Input({required:true}) slug='';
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
 challenge:Challenge|null=null;
 phone=''; name=''; code='';
 error=''; authError=''; dataError=''; formError=''; notice='';
 booting=true; busy=false; loading=false; classBusy:number|null=null;
 tab:MemberTab='memberMy'; tabs:MemberTab[]=['memberMy','memberPlans','memberClassNav','memberNotifications'];
 memberships:MemberSubscription[]=[]; requests:MemberPurchase[]=[]; classes:MemberClass[]=[];
 chosenPlan:number|null=null; method:MemberMethod='CASH'; reference='';
 ngOnInit(){void this.start();}
 get active(){return this.member?.linkStatus==='ACTIVE';}
 get pendingPurchase(){return this.requests.some(r=>r.status==='PENDING');}
 get plan(){return this.gym?.plans.find(x=>x.id===this.chosenPlan);}
 async start(){
   this.booting=true;this.error='';this.render();
   try{
    this.gym=await this.api.get<PublicMemberGym>('/member/gyms/'+encodeURIComponent(this.slug));
    if(this.chosenPlan===null)this.chosenPlan=this.gym.plans[0]?.id??null;
    await this.getSession();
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
 switchTab(tab:MemberTab){this.tab=tab;this.formError='';this.notice='';}
 changePhone(){this.challenge=null;this.name='';this.code='';this.authError='';}
 private digits(value:string){return value.replace(/[٠-٩۰-۹]/g,ch=>String(ch.charCodeAt(0)-(ch.charCodeAt(0)>=0x6F0?0x6F0:0x660)));}
 async sendCode(){
  if(this.busy)return;this.busy=true;this.authError='';this.code='';this.render();
  try{await this.api.csrf();const response=await this.api.post<Challenge>(this.authPath()+'/start',{phone:this.digits(this.phone.trim())});this.challenge={challengeId:response.challengeId};}
  catch(e){this.authError=platformError(e);}
  finally{this.busy=false;this.render();}
 }
 async verify(){
  if(this.busy||!this.challenge)return;this.busy=true;this.authError='';this.render();
  try{
   await this.api.csrf();
   const m=await this.api.post<MemberSession>(this.authPath()+'/verify',{challengeId:this.challenge.challengeId,code:this.digits(this.code.trim()),name:this.name.trim()});
   await this.api.csrf();
   this.member=m;this.challenge=null;this.name='';this.phone='';this.code='';this.tab='memberMy';
   if(this.active)await this.load();
  }catch(e){this.authError=platformError(e);}
  finally{this.busy=false;this.render();}
 }
 private clearMember(){this.member=null;this.challenge=null;this.name='';this.phone='';this.code='';this.memberships=[];this.requests=[];this.classes=[];this.reference='';this.formError='';this.dataError='';this.notice='';this.tab='memberMy';}
 async logout(){
  this.busy=true;this.dataError='';this.render();
  try{await this.api.csrf();await this.api.post('/member/auth/logout');this.clearMember();}
  catch(e){if(e instanceof HttpErrorResponse&&e.status===401)this.clearMember();else this.dataError=platformError(e);}
  finally{this.busy=false;this.render();}
 }
 async load(){
  if(!this.active)return;this.loading=true;this.dataError='';this.render();
  try{
   const [memberships,requests,classes]=await Promise.all([this.api.get<MemberSubscription[]>('/member/memberships'),this.api.get<MemberPurchase[]>('/member/requests'),this.api.get<MemberClass[]>('/member/classes')]);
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
   this.formError=code;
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
