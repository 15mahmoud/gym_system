import {ChangeDetectorRef, Component, ElementRef, Input, ViewChild, inject} from '@angular/core';
import {DecimalPipe} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {Icon} from './icons';
import {Member} from './models';
import {translate} from './i18n';
import {Lang, PlatformApi, platformError} from './platform-api';

@Component({selector:'orbit-member-recovery', imports:[FormsModule,Icon,DecimalPipe],templateUrl:'./member-recovery.html'})
export class MemberRecovery {
 @Input({required:true}) lang:Lang='ar';
 @Input({required:true}) slug='';
 @ViewChild('modal',{static:true}) modal!:ElementRef<HTMLDialogElement>;
 @ViewChild('linkField') linkField?:ElementRef<HTMLInputElement>;
 private api=inject(PlatformApi);
 private cdr=inject(ChangeDetectorRef);
 t=(key:string)=>translate(this.lang,key);
 member:Member|null=null;attested=false;busy=false;error='';link='';expiresInSeconds=0;feedback='';
 open(member:Member){this.reset();this.member=member;this.modal.nativeElement.showModal();}
 close(){if(!this.busy)this.modal.nativeElement.close();}
 reset(){this.member=null;this.attested=false;this.error='';this.link='';this.expiresInSeconds=0;this.feedback='';this.cdr.markForCheck();}
 async issue(){
  if(this.busy||!this.member||!this.attested||this.link)return;
  this.busy=true;this.error='';const id=this.member.id;this.cdr.markForCheck();
  try{
   await this.api.csrf();
   const response=await this.api.post<{token:string;expiresInSeconds:number}>('/member-staff/accounts/'+id+'/recovery');
   const fragment='#join/'+encodeURIComponent(this.slug)+'/recover/'+encodeURIComponent(response.token);
   this.link=location.origin+location.pathname+fragment;
   this.expiresInSeconds=response.expiresInSeconds;this.feedback='';
  }catch(e){this.error=platformError(e);}
  finally{this.busy=false;this.cdr.markForCheck();}
 }
 async copy(){
  if(!this.link)return;
  try{await navigator.clipboard.writeText(this.link);this.feedback='copiedLink';}
  catch{const field=this.linkField?.nativeElement;field?.focus();field?.select();this.feedback='selectLink';}
  this.cdr.markForCheck();
 }
}
