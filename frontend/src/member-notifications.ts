import {ChangeDetectorRef, Component, Input, OnInit, inject} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {Icon} from './icons';
import {MemberNotification, NotificationPreferences} from './operations-models';
import {Lang, PlatformApi, platformDate, platformError} from './platform-api';
import {translate} from './i18n';

@Component({selector:'orbit-member-notifications',imports:[FormsModule,Icon],templateUrl:'./member-notifications.html'})
export class MemberNotifications implements OnInit {
 @Input({required:true}) lang:Lang='ar';
 private api=inject(PlatformApi);
 private cdr=inject(ChangeDetectorRef);
 t=(key:string)=>translate(this.lang,key);
 date=(value:string)=>platformDate(this.lang,value);
 notice=''; error=''; preferenceError='';
 pending=true; saving=false;
 data:MemberNotification[]=[]; preferences:NotificationPreferences|null=null; savedOptIn=false;
 marking:number|null=null;
 get unread(){return this.data.filter(n=>!n.readAt).length;}
 ngOnInit(){void this.load();}
 private render(){this.cdr.markForCheck();}
 async load(){
  this.pending=true;this.error='';this.render();
  try{
   const prefs=await this.api.get<NotificationPreferences>('/member/notifications/preferences');
   if(prefs.renewalOptIn)await this.api.csrf();
   const items=prefs.renewalOptIn
    ? await this.api.post<MemberNotification[]>('/member/notifications/refresh',{})
    : await this.api.get<MemberNotification[]>('/member/notifications');
   this.data=items;this.preferences=prefs;this.savedOptIn=prefs.renewalOptIn;
  }catch(e){this.error=platformError(e);}
  finally{this.pending=false;this.render();}
 }
 async save(){
  if(this.saving||!this.preferences||this.preferences.renewalOptIn===this.savedOptIn)return;
  this.saving=true;this.preferenceError='';this.notice='';this.render();
  try{
   await this.api.csrf();
   const prefs=await this.api.put<NotificationPreferences>('/member/notifications/preferences',{renewalOptIn:this.preferences.renewalOptIn});
   this.preferences=prefs;this.savedOptIn=prefs.renewalOptIn;this.notice='notificationSaved';
   if(prefs.renewalOptIn){
    this.data=await this.api.post<MemberNotification[]>('/member/notifications/refresh',{});
   }
  }catch(e){this.preferenceError=platformError(e);}
  finally{this.saving=false;this.render();}
 }
 async read(notification:MemberNotification){
  if(this.marking!==null||notification.readAt)return;
  this.marking=notification.id;this.error='';this.render();
  try{
   await this.api.csrf();
   const result=await this.api.post<{readAt?:string}|null>('/member/notifications/'+notification.id+'/read');
   if(result?.readAt)notification.readAt=result.readAt;
   else{this.data=await this.api.get<MemberNotification[]>('/member/notifications');}
  }catch(e){this.error=platformError(e);}
  finally{this.marking=null;this.render();}
 }
}
