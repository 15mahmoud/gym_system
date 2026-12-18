import {ChangeDetectorRef, Component, Input, Output, EventEmitter, inject} from '@angular/core';
import { Icon } from './icons';
import { Lang, Period, PlatformApi, PlatformPlan, platformCurrency } from './platform-api';
import {translate} from './i18n';
@Component({selector:'orbit-landing',imports:[Icon],templateUrl:'./landing.html'})
export class Landing {
 @Input({required:true}) lang:Lang='ar';
 @Input() authenticated=false;
 @Output() changeLanguage=new EventEmitter<void>();
 private api=inject(PlatformApi);
 private cdr=inject(ChangeDetectorRef);
 plans:PlatformPlan[]=[]; period:Period='MONTHLY'; loaded=false;
 t=(key:string)=>translate(this.lang,key);
 money=(x:number)=>platformCurrency(this.lang,x);
 features=[{icon:'members',title:'featureMember',sub:'featureMemberSub',n:'01'},{icon:'checkins',title:'featureCheck',sub:'featureCheckSub',n:'02'},{icon:'finance',title:'featureFinance',sub:'featureFinanceSub',n:'03'}];
 constructor(){void this.load();}
 private async load(){try{this.plans=await this.api.get<PlatformPlan[]>('/platform/plans');}catch{this.plans=[];}finally{this.loaded=true;this.cdr.markForCheck();}}
 scroll(event:MouseEvent,id:string){event.preventDefault();document.getElementById(id)?.scrollIntoView({behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth'});}
 tilt(event:PointerEvent){if(event.pointerType!=='mouse'||matchMedia('(prefers-reduced-motion: reduce)').matches)return;const el=event.currentTarget as HTMLElement;const box=el.getBoundingClientRect();const x=(event.clientX-box.left)/box.width-.5;const y=(event.clientY-box.top)/box.height-.5;el.style.setProperty('--rx',(-y*9).toFixed(1)+'deg');el.style.setProperty('--ry',(x*11).toFixed(1)+'deg');}
 reset(event:PointerEvent){const el=event.currentTarget as HTMLElement;el.style.removeProperty('--rx');el.style.removeProperty('--ry');}
}
