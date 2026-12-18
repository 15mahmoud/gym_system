import {ChangeDetectorRef, Component, Input, Output, EventEmitter, OnDestroy, inject} from '@angular/core';
import { Icon } from './icons';
import { Lang, Period, PlatformApi, PlatformPlan, platformCurrency } from './platform-api';
import {translate} from './i18n';
@Component({selector:'orbit-landing',imports:[Icon],templateUrl:'./landing.html',styleUrl:'./landing-motion.css'})
export class Landing implements OnDestroy {
 @Input({required:true}) lang:Lang='ar';
 @Input() authenticated=false;
 @Output() changeLanguage=new EventEmitter<void>();
 private api=inject(PlatformApi);
 private cdr=inject(ChangeDetectorRef);
 plans:PlatformPlan[]=[]; period:Period='MONTHLY'; loaded=false;
 private frame=0;
 private tiltTarget:HTMLElement|null=null;
 private tiltPoint={x:0,y:0};
 t=(key:string)=>translate(this.lang,key);
 money=(x:number)=>platformCurrency(this.lang,x);
 features=[{icon:'members',title:'featureMember',sub:'featureMemberSub',n:'01'},{icon:'checkins',title:'featureCheck',sub:'featureCheckSub',n:'02'},{icon:'finance',title:'featureFinance',sub:'featureFinanceSub',n:'03'}];
 constructor(){void this.load();}
 ngOnDestroy(){cancelAnimationFrame(this.frame);}
 private async load(){try{this.plans=await this.api.get<PlatformPlan[]>('/platform/plans');}catch{this.plans=[];}finally{this.loaded=true;this.cdr.markForCheck();}}
 scroll(event:MouseEvent,id:string){event.preventDefault();document.getElementById(id)?.scrollIntoView({behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth'});}
 tilt(event:PointerEvent){
  if(event.pointerType!=='mouse'||!matchMedia('(hover: hover) and (pointer: fine) and (prefers-reduced-motion: no-preference)').matches)return;
  this.tiltTarget=event.currentTarget as HTMLElement;
  this.tiltPoint={x:event.clientX,y:event.clientY};
  if(this.frame)return;
  this.frame=requestAnimationFrame(()=>{
   this.frame=0;const el=this.tiltTarget;if(!el)return;
   const box=el.getBoundingClientRect();if(!box.width||!box.height)return;
   const x=(this.tiltPoint.x-box.left)/box.width-.5,y=(this.tiltPoint.y-box.top)/box.height-.5;
   el.style.setProperty('--scene-x',(-y*8).toFixed(2)+'deg');
   el.style.setProperty('--scene-y',(x*11).toFixed(2)+'deg');
  });
 }
 reset(event:PointerEvent){
  cancelAnimationFrame(this.frame);this.frame=0;this.tiltTarget=null;
  const el=event.currentTarget as HTMLElement;el.style.removeProperty('--scene-x');el.style.removeProperty('--scene-y');
 }
}
