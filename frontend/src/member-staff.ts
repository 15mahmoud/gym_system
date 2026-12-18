import {ChangeDetectorRef, Component, ElementRef, Input, OnInit, ViewChild, inject} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {Icon} from './icons';
import {MemberLink, MemberPurchase} from './member-models';
import {Lang, PlatformApi, platformCurrency, platformDate, platformError} from './platform-api';
import {translate} from './i18n';
type ReviewKind='links'|'requests';
type ReviewAction='approve'|'reject';
@Component({selector:'orbit-member-staff',imports:[FormsModule,Icon],templateUrl:'./member-staff.html'})
export class MemberStaff implements OnInit {
 @Input({required:true}) lang:Lang='ar'; @Input({required:true}) slug='';
 @ViewChild('urlInput') urlInput?:ElementRef<HTMLInputElement>;
 @ViewChild('reviewDialog') reviewDialog?:ElementRef<HTMLDialogElement>;
 private api=inject(PlatformApi); private cdr=inject(ChangeDetectorRef);
 t=(key:string)=>translate(this.lang,key);
 money=(x:number)=>platformCurrency(this.lang,x);
 date=(x:string)=>platformDate(this.lang,x);
 links:MemberLink[]=[]; requests:MemberPurchase[]=[];
 tab:ReviewKind='requests'; pendingOnly=true; error=''; feedback=''; formError='';
 qr=''; qrError=false; qrBusy=false; shareFeedback=''; loading=true; submitting=false; checked=false; reviewCode='';
 selected:{kind:ReviewKind; action:ReviewAction; record:MemberLink|MemberPurchase}|null=null;
 readonly localLink=['127.0.0.1','localhost','[::1]'].includes(location.hostname);
 get enrolmentUrl(){return location.origin+location.pathname+'#join/'+encodeURIComponent(this.slug);}
 get visibleLinks(){return this.pendingOnly?this.links.filter(x=>x.status==='PENDING'):this.links;}
 get visibleRequests(){return this.pendingOnly?this.requests.filter(x=>x.status==='PENDING'):this.requests;}
 get selectedPayment(){return this.selected?.kind==='requests'?this.selected.record as MemberPurchase:null;}
 get selectedLink(){return this.selected?.kind==='links'?this.selected.record as MemberLink:null;}
 get reviewCodeValid(){return /^[A-Z0-9]{12}$/.test(this.reviewCode.trim().toUpperCase());}
 get pendingLinks(){return this.links.filter(x=>x.status==='PENDING').length;}
 get pendingPurchases(){return this.requests.filter(x=>x.status==='PENDING').length;}
 ngOnInit(){void this.load();}
 private render(){this.cdr.markForCheck();}
 async load(){
  this.loading=true;this.error='';this.render();
  try{const [links,requests]=await Promise.all([this.api.get<MemberLink[]>('/member-staff/links'),this.api.get<MemberPurchase[]>('/member-staff/requests')]);this.links=links;this.requests=requests;}
  catch(e){this.error=platformError(e);}
  finally{this.loading=false;this.render();}
 }
 async copy(){
   try{await navigator.clipboard.writeText(this.enrolmentUrl);this.shareFeedback='copiedLink';}
   catch{this.urlInput?.nativeElement.focus();this.urlInput?.nativeElement.select();this.shareFeedback='selectLink';}
   this.render();
 }
 async generateQr(){
   if(this.qrBusy||this.qr)return;this.qrBusy=true;this.qrError=false;this.render();
   try{
    const encoder=(await import('qrcode')).default;
    this.qr=await encoder.toDataURL(this.enrolmentUrl,{width:384,margin:4,errorCorrectionLevel:'M'});
   }catch{this.qrError=true;}
   finally{this.qrBusy=false;this.render();}
 }
 review(kind:ReviewKind,action:ReviewAction,record:MemberLink|MemberPurchase){
   this.selected={kind,action,record};this.checked=false;this.reviewCode='';this.formError='';this.feedback='';this.render();
   requestAnimationFrame(()=>{const dialog=this.reviewDialog?.nativeElement;if(dialog&&!dialog.open)dialog.showModal();});
 }
 closeReview(){this.reviewDialog?.nativeElement.close();this.selected=null;this.checked=false;this.reviewCode='';this.formError='';this.render();}
 async confirm(){
  const current=this.selected;
  if(!current||this.submitting||current.action==='approve'&&(!this.checked||(this.selectedLink?.reviewProofRequired&&!this.reviewCodeValid)))return;
  this.submitting=true;this.formError='';this.render();
  try{
   await this.api.csrf();
   await this.api.post('/member-staff/'+current.kind+'/'+current.record.id+'/'+current.action,current.action==='approve'&&this.selectedLink?.reviewProofRequired?{reviewCode:this.reviewCode.trim().toUpperCase()}:{});
   this.closeReview();this.feedback='staffReviewDone';await this.load();
  }catch(e){this.formError=platformError(e);}
  finally{this.submitting=false;this.render();}
 }
}
