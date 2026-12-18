import { ChangeDetectorRef, Component, ElementRef, HostListener, ViewChild, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { Icon } from './icons';
import { Booking, CheckIn, Choice, Dashboard, Expense, Field, Form, GymClass, Member, Membership, Payment, Plan, Staff, User, View } from './models';
import { translate } from './i18n';
import { Landing } from './landing';
import { BillingPage } from './billing';
import { OperatorConsole } from './operator';
import { MemberPortal } from './member-portal';
import { MemberStaff } from './member-staff';
import { ImportMembers } from './import-members';
import { Renewals } from './renewals';
import { Billing } from './platform-api';
import { AttendanceScan } from './attendance-scan';
import { MemberRecovery } from './member-recovery';

interface DialogSpec { title:string; fields:Field[]; call:()=>Promise<unknown>; success:string; body?:string }
const views:View[]=['overview','members','memberships','plans','checkins','classes','finance','staff','billing','memberRequests','renewals','imports'];
const ownerNav:View[]=['finance','staff','billing','imports'];
@Component({selector:'gymdesk-app',imports:[CommonModule,FormsModule,Icon,Landing,BillingPage,OperatorConsole,MemberPortal,MemberStaff,ImportMembers,Renewals,AttendanceScan,MemberRecovery],templateUrl:'./app.html'})
export class App {
 private http=inject(HttpClient);
 private change=inject(ChangeDetectorRef);
 private render(){this.change.markForCheck();}
 screen:'home'|'login'|'register'|'operator'|'gym'|'join'|'missing'='home';
 operatorEntry:'checking'|'allowed'|'missing'='checking';
 operatorMfaRequired=false;
 private operatorEpoch=0;
 private gymBootStarted=false;
 joinSlug='';joinRecoveryToken='';joinRouteKey=0;
 platformBilling:Billing|null=null;
 @ViewChild('modal') modal?:ElementRef<HTMLDialogElement>;
 @ViewChild('main') main?:ElementRef<HTMLElement>;
 nav:View[]=[...views.slice(0,6),'memberRequests','renewals']; ownerNav=ownerNav;
 lang: 'ar'|'en'=(localStorage.getItem('nadiorbit-language')??localStorage.getItem('gymdesk-language'))==='en'?'en':'ar';
 get rtl(){return this.lang==='ar';}
 bookingsEnabled=true;bookingSettingsReady=false;bookingSettingsBusy=false;
 get visibleNav(){return this.nav.filter(x=>x!=='classes'||this.bookingsEnabled);}
 t=(key:string)=>translate(this.lang,key);
 page:View='overview';
 menuOpen=false; booting=true; loading=false; authBusy=false; formBusy=false;
 registerMode=false;
 gymSlug=''; username=''; password=''; gymName=''; displayName='';
 user:User|null=null;
 userEpoch=0;
 authError=''; dataError=''; formError='';
 toast=''; toastId=0;
 attendanceSearch='';
 memberSearch=''; memberFilter='current'; membershipSearch=''; membershipFilter='all';
 financeTab:'payments'|'expenses'='payments'; staffEnabled=true;
 members:Member[]=[]; plans:Plan[]=[]; memberships:Membership[]=[]; payments:Payment[]=[]; checkins:CheckIn[]=[]; expenses:Expense[]=[]; classes:GymClass[]=[]; staff:Staff[]=[];
 dashboard:Dashboard|null=null;
 selectedClass:GymClass|null=null; bookings:Booking[]=[]; bookingLoading=false;
 selectedReceipt:Payment|null=null;
 spec:DialogSpec|null=null; form:Form={};
 constructor(){this.syncLanguage();this.hashChange();}
 private async get<T>(endpoint:string){return await firstValueFrom(this.http.get<T>('/api'+endpoint));}
 private async req<T>(method:string,endpoint:string,body?:object){return await firstValueFrom(this.http.request<T>(method,'/api'+endpoint,{body}));}
 private syncLanguage(){document.documentElement.lang=this.lang;document.documentElement.dir=this.rtl?'rtl':'ltr';}
 switchLanguage(){this.lang=this.rtl?'en':'ar';localStorage.setItem('nadiorbit-language',this.lang);this.syncLanguage();}
 @HostListener('window:hashchange') hashChange(){
   const raw=location.hash.slice(1); const wanted=raw as View; const prev=this.screen;
   const join=/^join\/([a-z0-9][a-z0-9-]{1,62})(?:\/recover\/([A-Za-z0-9_-]{20,120}))?$/.exec(raw);
   const nextSlug=join?.[1]??'';
   if(nextSlug!==this.joinSlug||join?.[2]){this.joinRecoveryToken=join?.[2]??'';this.joinRouteKey++;}
   this.joinSlug=nextSlug;
   if(join?.[2])history.replaceState(null,'',location.pathname+location.search+'#join/'+nextSlug);
   this.screen=raw==='operator'?'operator':join?'join':raw==='register'?'register':raw==='login'?'login':views.includes(wanted)?'gym':(!raw||raw==='home')?'home':'missing';
   if(this.screen==='operator'&&prev!=='operator')void this.probeOperator();
   else if(this.screen!=='operator'&&prev==='operator'){++this.operatorEpoch;this.operatorEntry='checking';}
   if(!this.gymBootStarted&&this.screen!=='operator'&&this.screen!=='join'&&this.screen!=='missing'){
     this.gymBootStarted=true;void this.boot();
   }
   if((this.screen==='login'||this.screen==='register')&&this.user){this.screen='gym';}
   this.registerMode=this.screen==='register';
   this.page=views.includes(wanted)&&(!this.user||this.isOwner||!ownerNav.includes(wanted))?wanted:'overview';
   if(this.page==='classes'&&!this.bookingsEnabled)this.page='overview';
   if(this.page!=='classes')this.selectedClass=null;
   this.menuOpen=false;this.render();
 }
 private async probeOperator(){
   const epoch=++this.operatorEpoch;this.operatorEntry='checking';this.render();
   try{
     const entry=await this.get<{enabled:boolean;mfaRequired:boolean}>('/platform/operator-entry');
     if(epoch===this.operatorEpoch){this.operatorMfaRequired=entry.mfaRequired===true;this.operatorEntry=entry.enabled===true?'allowed':'missing';}
   }catch{if(epoch===this.operatorEpoch)this.operatorEntry='missing';}
   this.render();
 }
 link(page:View){return '#'+page;}
 navigate(event:MouseEvent,page:View){if(event.metaKey||event.ctrlKey||event.altKey||event.shiftKey)return;event.preventDefault();this.setPage(page);}
 setPage(page:View){if(location.hash==='#'+page){this.menuOpen=false;this.render();return;}location.hash=page;this.hashChange();requestAnimationFrame(()=>this.main?.nativeElement.focus());}
 async boot(){
   this.booting=true;this.authError='';
   try{this.user=await this.get<User>('/auth/me');this.hashChange();void this.refresh();void this.loadBilling();}
   catch(e){if(e instanceof HttpErrorResponse && e.status!==401)this.authError=this.error(e);}
   finally{this.booting=false;this.render();}
 }
 get isOwner(){return this.user?.role==='OWNER';}
 private async loadBilling(){if(!this.isOwner)return;const epoch=this.userEpoch;try{const value=await this.get<Billing>('/platform/billing');if(epoch===this.userEpoch)this.updateBilling(value);}catch{}}
 updateBilling(value:Billing){const unlocked=this.platformBilling?.canOperate===false&&value.canOperate;this.platformBilling=value;this.render();if(unlocked)void this.refresh();}
 switchAuth(register:boolean){this.authError='';this.password='';location.hash=register?'register':'login';this.hashChange();}
 async auth(){
   if(this.authBusy)return;
   this.authBusy=true;this.authError='';
   try{
     await this.get('/auth/csrf');
     const body:Record<string,string>={gymSlug:this.gymSlug.trim().toLowerCase(),username:this.username.trim(),password:this.password};
     if(this.registerMode){body['gymName']=this.gymName.trim();body['displayName']=this.displayName.trim();}
     const user=await this.req<User>('POST',this.registerMode?'/auth/register':'/auth/login',body);
     await this.get('/auth/csrf');this.user=user;
     this.password=''; this.gymName=''; this.displayName=''; this.reset(); this.setPage('overview');void this.refresh();void this.loadBilling();
   }catch(e){this.user=null;this.authError=this.error(e);}
   finally{this.authBusy=false;this.render();}
 }
 async logout(){try{await this.get('/auth/csrf');await this.req('POST','/auth/logout',{});}catch(e){if(!(e instanceof HttpErrorResponse && e.status===401)){this.notice(this.error(e));return;}}this.clear();}
 private reset(){
   this.userEpoch++;this.platformBilling=null;this.members=[];this.plans=[];this.memberships=[];this.checkins=[];this.payments=[];this.expenses=[];this.classes=[];this.staff=[];this.dashboard=null;
   this.selectedClass=null;this.selectedReceipt=null;this.bookings=[];this.dataError='';this.toast='';this.toastId++;this.staffEnabled=true;
   this.memberFilter='current';this.memberSearch='';this.membershipFilter='all';this.membershipSearch='';this.financeTab='payments';
 }
 private clear(){this.bookingSettingsReady=false;this.bookingsEnabled=true;this.closeDialog();this.user=null;this.reset();this.registerMode=false;this.username='';this.gymSlug='';this.authError='';location.hash='login';this.hashChange();this.render();}
 private error(e:unknown){
   if(!(e instanceof HttpErrorResponse))return 'error';
   if(e.status===0||(e.status>=502&&e.status<=504))return 'offline';
   const code=typeof e.error?.code==='string'?e.error.code:'';
   if(code && translate('en',code)!==code)return code;
   if(e.status===401)return this.user?'UNAUTHENTICATED':'INVALID_CREDENTIALS';
   if(e.status===403)return 'FORBIDDEN';if(e.status===404)return 'NOT_FOUND';if(e.status===400)return 'invalid';
   return 'error';
 }
 async refresh(){
   if(!this.user)return;
   const epoch=this.userEpoch;const jobs:Promise<void>[]=[];
   const job=<T>(endpoint:string,write:(r:T)=>void)=>{jobs.push(this.get<T>(endpoint).then(r=>{if(epoch===this.userEpoch)write(r);}));};
   this.loading=true;this.dataError='';this.render();
   job<Dashboard>('/dashboard',r=>this.dashboard=r);job<Member[]>('/members',r=>this.members=r);job<Plan[]>('/plans',r=>this.plans=r);
   jobs.push(this.get<{bookingsEnabled:boolean}>('/gym-settings').then(settings=>{
     if(epoch===this.userEpoch){this.bookingsEnabled=settings.bookingsEnabled;this.bookingSettingsReady=true;if(!settings.bookingsEnabled&&this.page==='classes')this.setPage('overview');}
   }).catch(e=>{if(e instanceof HttpErrorResponse&&e.status===404)return;throw e;}));
   job<Membership[]>('/memberships',r=>this.memberships=r);job<Payment[]>('/payments',r=>this.payments=r);job<CheckIn[]>('/check-ins',r=>this.checkins=r);job<GymClass[]>('/classes',r=>this.classes=r);
   if(this.isOwner){
     job<Expense[]>('/expenses',r=>this.expenses=r);
     jobs.push(this.get<Staff[]>('/staff').then(r=>{if(epoch===this.userEpoch)this.staff=r;}).catch(e=>{if(e instanceof HttpErrorResponse&&e.status===404){if(epoch===this.userEpoch)this.staffEnabled=false;return;}throw e;}));
   }
   const results=await Promise.allSettled(jobs);
   if(epoch!==this.userEpoch)return;
   const failures=results.filter((r):r is PromiseRejectedResult=>r.status==='rejected');
   if(failures.some(r=>r.reason instanceof HttpErrorResponse && r.reason.status===401)){this.clear();this.authError='UNAUTHENTICATED';this.render();return;}
   if(failures.length)this.dataError=failures.every(r=>this.error(r.reason)==='offline')?'offline':'refreshError';
   this.loading=false;this.render();
 }
 notice(code:string){this.toast=code;this.render();const id=++this.toastId;window.setTimeout(()=>{if(id===this.toastId){this.toast='';this.render();}},4300);}
 private open(spec:DialogSpec,form:Form){
   this.spec=spec;this.form=form;this.formError='';this.formBusy=false;this.render();
   requestAnimationFrame(()=>{ const el=this.modal?.nativeElement;if(el&&!el.open)el.showModal();});
 }
 closeDialog(){this.modal?.nativeElement.close();this.spec=null;this.formError='';this.formBusy=false;this.render();}
 async submit(){
   if(!this.spec||this.formBusy)return;
   const spec=this.spec;this.formBusy=true;this.formError='';
   try{
     await spec.call();
     this.closeDialog();this.notice(spec.success);
     await this.refresh();
     if(this.selectedClass){const fresh=this.classes.find(c=>c.id===this.selectedClass?.id);if(fresh)await this.openBookings(fresh);}
   }catch(e){this.formError=this.error(e);if(this.formError==='UNAUTHENTICATED'){this.clear();this.authError='UNAUTHENTICATED';}
     else if(this.formError==='CSRF'){try{await this.get('/auth/csrf');}catch{}}
   }finally{this.formBusy=false;this.render();}
 }
 today(){const parts=new Intl.DateTimeFormat('en-CA',{timeZone:'Africa/Cairo',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(new Date());return ['year','month','day'].map(type=>parts.find(p=>p.type===type)?.value).join('-');}
 nextDay(s:string){let d=new Date(s+'T12:00:00Z');if(isNaN(d.getTime()))return this.today();d.setUTCDate(d.getUTCDate()+1);return d.toISOString().slice(0,10);}
 date(value:string|undefined,options:Intl.DateTimeFormatOptions={month:'short',day:'numeric',year:'numeric'}){
   if(!value)return '—';const source=value.length===10?value+'T12:00:00Z':value+(value.length===16||value.length===19?'Z':'');const d=new Date(source);if(isNaN(d.valueOf()))return '—';
   const zone=value.length===16||value.length===19?'UTC':'Africa/Cairo';
   return new Intl.DateTimeFormat(this.rtl?'ar-EG':'en-GB',{...options,timeZone:zone}).format(d);
 }
 time(value:string){return this.date(value,{month:'short',day:'numeric',hour:'numeric',minute:'2-digit'});}
 count(value:number|undefined){return new Intl.NumberFormat(this.rtl?'ar-EG':'en-GB').format(value??0);}
 money(value:number|null|undefined){return value===null||value===undefined?'—':new Intl.NumberFormat(this.rtl?'ar-EG':'en-GB',{style:'currency',currency:'EGP',maximumFractionDigits:2,minimumFractionDigits:0}).format(value);}
 get chartMax(){return Math.max(1,...(this.dashboard?.paymentsByDay??[]).map(d=>d.amount));}
 bar(amount:number){return Math.max(0,amount/this.chartMax*100);}
 get initials(){return this.user?.displayName.trim().split(/\s+/).map(p=>p[0]).slice(0,2).join('')||'G';}
 memberName(id:number){return this.members.find(m=>m.id===id)?.name||'#'+id;}
 planName(id:number){return this.plans.find(p=>p.id===id)?.name||'#'+id;}
 memberStatus(id:number){const all=this.memberships.filter(m=>m.memberId===id);return all.find(m=>m.status==='ACTIVE')?.status??all.find(m=>m.status==='FROZEN')?.status??all.find(m=>m.status==='UPCOMING')?.status??all.sort((a,b)=>b.id-a.id)[0]?.status??'noMembership';}
 get visibleMembers(){
   const q=this.memberSearch.trim().toLocaleLowerCase();
   return this.members.filter(m=>(this.memberFilter==='all'||m.archived===(this.memberFilter==='archived'))&&(!q||[m.name,m.phone,m.email].some(s=>s?.toLocaleLowerCase().includes(q))));
 }
 get visibleMemberships(){
   const q=this.membershipSearch.trim().toLocaleLowerCase();
   return this.memberships.filter(m=>(this.membershipFilter==='all'||m.status===this.membershipFilter)&&(!q||[this.memberName(m.memberId),this.planName(m.planId)].some(s=>s.toLocaleLowerCase().includes(q))));
 }
 get statuses(){return ['ACTIVE','UPCOMING','EXPIRED','FROZEN','CANCELLED'];}
 private str(key:string){return String(this.form[key]??'').trim();}
 private num(key:string){return Number(this.form[key]);}
 private bool(key:string){return !!this.form[key];}
 private field(key:string,label=key,type='text',opts:Partial<Field>={}):Field{return {key,label,type,...opts};}
 private select(key:string,label:string,options:Choice[]):Field{return this.field(key,label,'select',{required:true,options});}
 memberOptions(){return this.members.filter(m=>!m.archived).map(m=>({value:m.id,label:m.name+' · '+m.phone}));}
 private formAction(title:string,fields:Field[],values:Form,method:string,url:string,payload:()=>object){
   this.open({title,fields,call:()=>this.req(method,url,payload()),success:'saved'},values);
 }
 private confirm(title:string,url:string,method='POST',body='confirmAction'){
   this.open({title,fields:[],body,call:()=>this.req(method,url,method==='POST'?{}:undefined),success:'confirmed'},{});
 }
 editMember(m?:Member){
   const fields=[this.field('name','name','text',{required:true,maxLength:120}),this.field('phone','phone','tel',{required:true,maxLength:35}),this.field('email','email','email',{maxLength:160}),this.field('notes','notes','textarea',{wide:true,maxLength:500})];
   this.formAction(m?'edit':'addMember',fields,{name:m?.name??'',phone:m?.phone??'',email:m?.email??'',notes:m?.notes??''},m?'PUT':'POST',m?'/members/'+m.id:'/members',()=>({name:this.str('name'),phone:this.str('phone'),email:this.str('email'),notes:this.str('notes')}));
 }
 archiveMember(m:Member){this.confirm(m.archived?'restore':'archive','/members/'+m.id+'/'+(m.archived?'restore':'archive'),'POST',m.archived?'confirmAction':'archiveWarning');}
 editPlan(p?:Plan){
   const fields=[this.field('name','name','text',{required:true,maxLength:120}),this.field('durationDays','duration','number',{required:true,min:1,max:3650}),this.field('price','price','number',{required:true,min:0,step:'0.01'}),this.field('active','available','checkbox')];
   this.formAction(p?'edit':'addPlan',fields,{name:p?.name??'',durationDays:p?.durationDays??30,price:p?.price??null,active:p?.active??true},p?'PUT':'POST',p?'/plans/'+p.id:'/plans',()=>({name:this.str('name'),durationDays:this.num('durationDays'),price:this.num('price'),active:this.bool('active')}));
 }
 newMembership(member?:number,existing?:Membership){
   const startDate=existing?.endDate&&existing.endDate>=this.today()?this.nextDay(existing.endDate):this.today();
   const plans=this.plans.filter(p=>p.active).map(p=>({value:p.id,label:p.name+' · '+this.money(p.price)}));
   this.formAction(existing?'renew':'addMembership',[this.select('memberId','member',this.memberOptions()),this.select('planId','plan',plans),this.field('startDate','startDate','date',{required:true})],{memberId:member??null,planId:plans.some(p=>p.value===existing?.planId)?existing!.planId:null,startDate},'POST','/memberships',()=>({memberId:this.num('memberId'),planId:this.num('planId'),startDate:this.str('startDate')}));
 }
 membershipAction(action:'freeze'|'resume'|'cancel',m:Membership){this.confirm(action==='cancel'?'cancelMembership':action,'/memberships/'+m.id+'/'+action,'POST',action==='cancel'?'cancelWarning':'confirmAction');}
 async toggleBookings(value:boolean){
   if(!this.isOwner||!this.bookingSettingsReady||this.bookingSettingsBusy)return;
   this.bookingSettingsBusy=true;const epoch=this.userEpoch;this.render();
   try{await this.get('/auth/csrf');const prefs=await this.req<{bookingsEnabled:boolean}>('PUT','/gym-settings',{bookingsEnabled:value});
    if(epoch===this.userEpoch){this.bookingsEnabled=prefs.bookingsEnabled;this.notice('saved');}
   }catch(e){if(epoch===this.userEpoch)this.notice(this.error(e));}
   finally{this.bookingSettingsBusy=false;this.render();}
 }
 scannedVisit(visit:CheckIn){if(!this.user)return;this.checkins=[visit,...this.checkins.filter(c=>c.id!==visit.id)];void this.refresh();}
 voidVisit(visit:CheckIn){
   if(!this.isOwner||visit.voidedAt)return;
   this.formAction('attendanceVoid',[this.field('reason','attendanceReason','text',{required:true,minLength:3,maxLength:200,wide:true})],{reason:''},'POST','/check-ins/'+visit.id+'/void',()=>({reason:this.str('reason')}));
 }
 get attendanceMembers(){
   const q=this.attendanceSearch.trim().toLocaleLowerCase().replace(/[٠-٩۰-۹]/g,ch=>String(ch.charCodeAt(0)-(ch.charCodeAt(0)>=0x6F0?0x6F0:0x660)));
   return this.members.filter(m=>!m.archived&&(m.id===Number(this.form['memberId'])||!q||m.name.toLocaleLowerCase().includes(q)||m.phone.includes(q)||String(m.id)===q.replace(/^#/,'') )).slice(0,100);
 }
 checkIn(member?:number){this.attendanceSearch='';this.formAction('recordCheck',[this.field('memberId','member','attendance-member',{required:true,wide:true})],{memberId:member??null},'POST','/check-ins',()=>({memberId:this.num('memberId')}));}
 addPayment(m?:Membership){
   const owed=this.memberships.filter(x=>x.balance>0&&x.status!=='CANCELLED');
   this.formAction('addPayment',[this.select('membershipId','memberships',owed.map(x=>({value:x.id,label:this.memberName(x.memberId)+' · '+this.planName(x.planId)+' · '+this.money(x.balance)}))),this.field('amount','amount','number',{required:true,min:.01,step:'.01'}),this.select('method','method',['CASH','VODAFONE_CASH','CARD','TRANSFER'].map(value=>({value,label:this.t(value)}))),this.field('notes','notes','textarea',{wide:true,maxLength:500})],{membershipId:m?.id??null,amount:m?.balance??null,method:'CASH',notes:''},'POST','/payments',()=>({membershipId:this.num('membershipId'),amount:this.num('amount'),method:this.str('method'),notes:this.str('notes')}));
 }
 addExpense(){
   this.formAction('addExpense',[this.field('title','title','text',{required:true,maxLength:120}),this.field('category','category','text',{required:true,maxLength:80}),this.field('amount','amount','number',{required:true,min:.01,step:'.01'}),this.field('date','date','date',{required:true}),this.field('notes','notes','textarea',{wide:true,maxLength:500})],{title:'',category:'',amount:null,date:this.today(),notes:''},'POST','/expenses',()=>({title:this.str('title'),category:this.str('category'),amount:this.num('amount'),date:this.str('date'),notes:this.str('notes')}));
 }
 editClass(c?:GymClass){
   this.formAction(c?'edit':'addClass',[this.field('name','className','text',{required:true,maxLength:120}),this.field('trainer','trainer','text',{required:true,maxLength:120}),this.field('startsAt','startsAt','datetime-local',{required:true}),this.field('capacity','capacity','number',{required:true,min:1,max:1000})],{name:c?.name??'',trainer:c?.trainer??'',startsAt:c?.startsAt.slice(0,16)??this.nextDay(this.today())+'T18:00',capacity:c?.capacity??12},c?'PUT':'POST',c?'/classes/'+c.id:'/classes',()=>({name:this.str('name'),trainer:this.str('trainer'),startsAt:this.str('startsAt'),capacity:this.num('capacity')}));
 }
 cancelClass(c:GymClass){this.confirm('cancelClass','/classes/'+c.id+'/cancel','POST','cancelWarning');}
 async openBookings(c:GymClass){this.selectedClass=c;this.bookingLoading=true;this.render();try{const list=await this.get<Booking[]>('/classes/'+c.id+'/bookings');if(this.selectedClass?.id===c.id)this.bookings=list;}catch(e){this.bookings=[];this.notice(this.error(e));}finally{this.bookingLoading=false;this.render();}}
 closeBookings(){this.selectedClass=null;this.bookings=[];}
 addBooking(c:GymClass){this.formAction('addBooking',[this.select('memberId','member',this.memberOptions())],{memberId:null},'POST','/classes/'+c.id+'/bookings',()=>({memberId:this.num('memberId')}));}
 removeBooking(c:GymClass,b:Booking){this.confirm('removeBooking','/classes/'+c.id+'/bookings/'+b.id,'DELETE');}
 editStaff(s?:Staff){
   const fields:Field[]=[this.field('displayName','displayName','text',{required:true,maxLength:100}),this.select('role','role',[{value:'OWNER',label:this.t('owner')},{value:'RECEPTION',label:this.t('desk')}]),this.field('password','password','password',{required:!s,maxLength:100})];
   if(s)fields.push(this.field('active','active','checkbox'));else fields.unshift(this.field('username','username','text',{required:true,maxLength:60}));
   this.formAction(s?'edit':'addStaff',fields,{username:s?.username??'',displayName:s?.displayName??'',role:s?.role??'RECEPTION',password:'',active:s?.active??true},s?'PUT':'POST',s?'/staff/'+s.id:'/staff',()=>{const base={displayName:this.str('displayName'),role:this.str('role')};const password=String(this.form['password']??'');return s?{...base,active:this.bool('active'),...(password?{password}:{})}:{...base,username:this.str('username'),password};});
 }
 openReceipt(p:Payment){this.selectedReceipt=p;requestAnimationFrame(()=>{const dialog=document.querySelector<HTMLDialogElement>('#receipt');if(dialog&&!dialog.open)dialog.showModal();});}
 closeReceipt(){document.querySelector<HTMLDialogElement>('#receipt')?.close();this.selectedReceipt=null;}
 print(){window.print();}
 csv(section:'members'|'payments'|'expenses'|'checkins'|'memberships'){
   if(!this.isOwner)return;
   let keys:string[]=[];let rows:(string|number)[][]=[];
   if(section==='members'){keys=['name','phone','email','status','notes'];rows=this.visibleMembers.map(m=>[m.name,m.phone,m.email??'',this.t(m.archived?'archived':this.memberStatus(m.id)),m.notes??'']);}
   if(section==='payments'){keys=['member','amount','method','date','notes'];rows=this.payments.map(p=>[this.memberName(p.memberId),p.amount,this.t(p.method),p.paidAt,p.notes??'']);}
   if(section==='expenses'){keys=['title','category','amount','date','notes'];rows=this.expenses.map(e=>[e.title,e.category,e.amount,e.date,e.notes??'']);}
   if(section==='checkins'){keys=['member','date'];rows=this.checkins.map(c=>[this.memberName(c.memberId),c.checkedInAt]);}
   if(section==='memberships'){keys=['member','plan','startDate','endDate','status','price','paid','balance'];rows=this.visibleMemberships.map(m=>[this.memberName(m.memberId),this.planName(m.planId),m.startDate,m.endDate,this.t(m.status),m.price,m.paid,m.balance]);}
   const clean=(v:string|number)=>{let s=String(v);if(typeof v==='string'&&(/^[=+\-@]/.test(s.trimStart())||/^[\t\r\n]/.test(s)))s="'"+s;return '"'+s.replaceAll('"','""')+'"';};
   const content='\uFEFF'+[keys.map(k=>this.t(k)),...rows].map(r=>r.map(clean).join(',')).join('\r\n');
   const url=URL.createObjectURL(new Blob([content],{type:'text/csv;charset=utf-8'}));const a=document.createElement('a');a.href=url;a.download='nadiorbit-'+section+'-'+this.today()+'.csv';a.click();window.setTimeout(()=>URL.revokeObjectURL(url),5000);
 }
}
