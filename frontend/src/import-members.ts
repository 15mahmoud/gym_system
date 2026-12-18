import {ChangeDetectorRef, Component, EventEmitter, Input, OnDestroy, Output, inject} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {HttpErrorResponse} from '@angular/common/http';
import {Icon} from './icons';
import {ImportPreview, ImportResult} from './operations-models';
import {Lang, PlatformApi, platformCurrency, platformError} from './platform-api';
import {translate} from './i18n';
const rowArabic:Record<string,string>={
 'Formulas and Excel error cells are not allowed.':'المعادلات وخلايا أخطاء إكسل غير مسموح بها.',
 'A value has no supported column heading.':'فيه قيمة تحت عمود اسمه غير مدعوم.',
 'Use a literal name without control characters.':'اكتب الاسم كنص عادي بدون رموز تحكّم.',
 'Enter a valid phone number (6–16 digits).':'اكتب رقم تليفون صحيح من ٦ إلى ١٦ رقم.',
 'Check name.':'راجع الاسم.',
 'Check phone.':'راجع رقم التليفون.',
 'Check email.':'راجع البريد الإلكتروني.',
 'Phone already exists in this gym.':'رقم التليفون موجود بالفعل في الجيم.',
 'Phone repeats in the file.':'رقم التليفون متكرر في الملف.',
 'Select the exact name of one active existing plan.':'اكتب الاسم المطابق لباقة نشطة موجودة.',
 'Enter startDate as YYYY-MM-DD between 2000 and 2200.':'اكتب تاريخ البداية بصيغة سنة-شهر-يوم بين ٢٠٠٠ و٢٢٠٠.',
 'Enter endDate as YYYY-MM-DD between 2000 and 2200.':'اكتب تاريخ النهاية بصيغة سنة-شهر-يوم بين ٢٠٠٠ و٢٢٠٠.',
 'endDate cannot precede startDate.':'تاريخ النهاية لازم يكون في نفس يوم البداية أو بعده.',
 'Enter price as non-negative EGP with up to two decimal places.':'اكتب السعر بالجنيه المصري، غير سالب وبحد أقصى منزلتين عشريتين.',
 'Enter paid as non-negative EGP with up to two decimal places.':'اكتب المدفوع بالجنيه المصري، غير سالب وبحد أقصى منزلتين عشريتين.',
 'Opening paid balance cannot exceed price.':'الرصيد المدفوع الافتتاحي لا يمكن يتجاوز السعر.',
};


@Component({selector:'orbit-import-members',imports:[FormsModule,Icon],templateUrl:'./import-members.html'})
export class ImportMembers implements OnDestroy {
 @Input({required:true}) lang:Lang='ar';
 @Output() imported=new EventEmitter<void>();
 private api=inject(PlatformApi);
 private cdr=inject(ChangeDetectorRef);
 readonly pageSize=35;
 file:File|null=null;
 report:ImportPreview|null=null;
 result:ImportResult|null=null;
 loading=false; committing=false; preparingTemplate=false;
 confirmed=false; showIssues=false; page=0; error=''; superseded=false; expired=false;
 private timer?:number;
 t=(key:string)=>translate(this.lang,key);
 fmt=(value:number)=>new Intl.NumberFormat(this.lang==='ar'?'ar-EG':'en-GB').format(value);
 money=(value:number|null)=>platformCurrency(this.lang,value);
 get rows(){return this.showIssues?this.report?.rows.filter(r=>r.errors.length)??[]:this.report?.rows??[];}
 get pageRows(){return this.rows.slice(this.page*this.pageSize,(this.page+1)*this.pageSize);}
 get pageCount(){return Math.max(1,Math.ceil(this.rows.length/this.pageSize));}
 get canCommit(){return !!this.report?.token&&this.report.total>0&&this.report.valid===this.report.total&&this.report.invalid===0&&!this.expired&&!this.superseded;}
 private render(){this.cdr.markForCheck();}
 ngOnDestroy(){this.clearTimer();}
 private clearTimer(){if(this.timer!==undefined){window.clearTimeout(this.timer);this.timer=undefined;}}
 private clearReport(){this.clearTimer();this.report=null;this.error='';this.expired=false;this.superseded=false;this.confirmed=false;this.showIssues=false;this.page=0;this.result=null;}
 select(event:Event){
   const input=event.target as HTMLInputElement;
   this.clearReport();const file=input.files?.[0]??null;this.file=null;
   if(!file)return;
   if(!/\.(xlsx|csv)$/i.test(file.name)){this.error='importType';input.value='';return;}
   if(file.size>512*1024){this.error='importFileTooBig';input.value='';return;}
   this.file=file;
 }
 async template(){
   if(this.preparingTemplate)return;this.preparingTemplate=true;this.error='';this.render();
   try{
    const blob=await this.api.blob('/imports/members/template');
    const url=URL.createObjectURL(blob);const a=document.createElement('a');a.href=url;a.download='nadiorbit-members-template.csv';a.click();
    window.setTimeout(()=>URL.revokeObjectURL(url),1200);
   }catch(e){this.error=platformError(e);}
   finally{this.preparingTemplate=false;this.render();}
 }
 async preview(){
   if(!this.file||this.loading||this.committing)return;
   this.clearReport();this.loading=true;this.render();
   const data=new FormData();data.append('file',this.file,this.file.name);
   try{
    await this.api.csrf();
    this.report=await this.api.post<ImportPreview>('/imports/members/preview',data);
    this.showIssues=this.report.invalid>0&&this.report.rows.some(x=>x.errors.length>0);
    if(this.report.token&&this.report.expiresInSeconds>0)this.timer=window.setTimeout(()=>{this.expired=true;this.confirmed=false;this.render();},Math.max(1,this.report.expiresInSeconds??600)*1000);
   }catch(e){this.error=e instanceof HttpErrorResponse&&e.status===413?'importFileTooBig':platformError(e);}
   finally{this.loading=false;this.render();}
 }
 toggleIssues(){
   this.showIssues=!this.showIssues;this.page=0;
 }
 rowError(issue:string){
   const msg=this.t(issue);
   if(msg!==issue||this.lang==='en')return msg;
   return rowArabic[issue]??this.t('importUnknownIssue');
 }
 async commit(){
  if(!this.confirmed||!this.canCommit||!this.report?.token||this.loading||this.committing)return;
  const token=this.report.token;this.committing=true;this.error='';this.render();
  try{
   await this.api.csrf();
   const result=await this.api.post<ImportResult>('/imports/members/commit',{token});
   this.clearReport();this.file=null;this.result=result;this.imported.emit();
  }catch(e){
   this.error=platformError(e);this.confirmed=false;
   if(e instanceof HttpErrorResponse&&[400,404,409,410,422].includes(e.status))this.superseded=true;
  }finally{this.committing=false;this.render();}
 }
 restart(){this.file=null;this.clearReport();}
}
