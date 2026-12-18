import {ChangeDetectorRef, Component, ElementRef, Input, OnInit, ViewChild, inject} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {Icon} from './icons';
import {RenewalRow, RenewalSettings, RenewalStatus, RenewalSummary} from './operations-models';
import {Lang, PlatformApi, platformDate, platformError} from './platform-api';
import {translate} from './i18n';

@Component({selector:'orbit-renewals',imports:[Icon,FormsModule],templateUrl:'./renewals.html'})
export class Renewals implements OnInit {
 @Input({required:true}) lang:Lang='ar';
 @Input() owner=false;
 @ViewChild('contactDialog') contactDialog?:ElementRef<HTMLDialogElement>;
 private api=inject(PlatformApi);
 private cdr=inject(ChangeDetectorRef);
 t=(key:string)=>translate(this.lang,key);
 fmt=(value:number)=>new Intl.NumberFormat(this.lang==='ar'?'ar-EG':'en-GB').format(value);
 date=(value:string|null)=>platformDate(this.lang,value);
 tabs:{status:RenewalStatus;label:string;count:keyof RenewalSummary['counts'];icon:string}[]=[
  {status:'EXPIRING',label:'EXPIRING',count:'expiring',icon:'clock'},
  {status:'EXPIRED',label:'EXPIRED',count:'expired',icon:'alert'},
  {status:'PENDING',label:'PENDING_RENEWAL',count:'pending',icon:'finance'},
  {status:'RENEWED',label:'RENEWED',count:'renewed',icon:'checkins'},
 ];
 tab:RenewalStatus='EXPIRING'; summary:RenewalSummary|null=null;
 settings:RenewalSettings|null=null; selected:RenewalRow|null=null; search='';
 loading=true; settingsLoading=false; contactBusy=false; settingsBusy=false;
 error=''; settingsError=''; contactError=''; feedback='';
 get rows(){
  const q=this.search.trim().toLowerCase();
  return this.summary?.items.filter(r=>r.status===this.tab&&(!q||r.memberName.toLowerCase().includes(q)||r.phone.includes(q)))??[];
 }
 private render(){this.cdr.markForCheck();}
 ngOnInit(){void this.load();if(this.owner)void this.loadSettings();}
 async load(){
  this.loading=true;this.error='';this.render();
  try{this.summary=await this.api.get<RenewalSummary>('/renewals');}catch(e){this.error=platformError(e);}
  finally{this.loading=false;this.render();}
 }
 async loadSettings(){
  if(!this.owner)return;
  this.settingsLoading=true;this.settingsError='';this.render();
  try{this.settings=await this.api.get<RenewalSettings>('/renewals/settings');}catch(e){this.settingsError=platformError(e);}
  finally{this.settingsLoading=false;this.render();}
 }
 showContact(row:RenewalRow){
  this.selected=row;this.contactError='';this.render();requestAnimationFrame(()=>{const d=this.contactDialog?.nativeElement;if(d&&!d.open)d.showModal();});
 }
 closeContact(){this.contactDialog?.nativeElement.close();this.selected=null;this.contactError='';this.render();}
 async contact(){
  if(this.contactBusy||!this.selected)return;
  this.contactBusy=true;this.contactError='';this.feedback='';this.render();
  const row=this.selected;
  try{
   await this.api.csrf();
   const response=await this.api.post<{lastContactAt:string}>('/renewals/'+row.membershipId+'/contacted');
   row.lastContactAt=response.lastContactAt;
   this.closeContact();this.feedback='renewalLogged';
  }catch(e){this.contactError=platformError(e);}
  finally{this.contactBusy=false;this.render();}
 }
 async saveSettings(){
  if(!this.settings||!this.owner||this.settingsBusy)return;
  this.settingsBusy=true;this.settingsError='';this.feedback='';this.render();
  try{
   await this.api.csrf();
   this.settings=await this.api.put<RenewalSettings>('/renewals/settings',this.settings);
   this.feedback='renewalSettingsSaved';
  }catch(e){this.settingsError=platformError(e);}
  finally{this.settingsBusy=false;this.render();}
 }
 dateTime(instant:string){
  const date=new Date(instant);if(isNaN(date.valueOf()))return this.t('renewalNoContact');
  return new Intl.DateTimeFormat(this.lang==='ar'?'ar-EG':'en-GB',{dateStyle:'medium',timeStyle:'short',timeZone:'Africa/Cairo'}).format(date);
 }
}
