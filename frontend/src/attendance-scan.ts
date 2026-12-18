import {ChangeDetectorRef, Component, ElementRef, EventEmitter, HostListener, Input, NgZone, OnDestroy, Output, ViewChild, inject} from '@angular/core';
import {Icon} from './icons';
import {translate} from './i18n';
import {CheckIn} from './models';
import {Lang, PlatformApi, platformError} from './platform-api';

@Component({selector:'orbit-attendance-scan',imports:[Icon],templateUrl:'./attendance-scan.html'})
export class AttendanceScan implements OnDestroy {
 @Input({required:true}) lang:Lang='ar';
 @Output() recorded=new EventEmitter<CheckIn>();
 @Output() manual=new EventEmitter<void>();
 @ViewChild('preview',{static:true}) preview!:ElementRef<HTMLVideoElement>;
 private api=inject(PlatformApi);private cdr=inject(ChangeDetectorRef);private zone=inject(NgZone);
 private stream:MediaStream|null=null;private frame=0;private epoch=0;
 private canvas=document.createElement('canvas');
 busy=false;scanning=false;error='';feedback='';
 t=(key:string)=>translate(this.lang,key);
 private render(){this.cdr.markForCheck();}
 async open(){
  if(this.busy||this.scanning)return;
  this.error='';this.feedback='';
  if(!window.isSecureContext||!navigator.mediaDevices?.getUserMedia){this.error='attendanceCameraUnavailable';return;}
  const stamp=++this.epoch;
  this.busy=true;this.render();
  try{
   const decoder=(await import('jsqr')).default;
   if(stamp!==this.epoch)return;
   const stream=await navigator.mediaDevices.getUserMedia({audio:false,video:{facingMode:{ideal:'environment'},width:{ideal:720},height:{ideal:540}}});
   if(stamp!==this.epoch){stream.getTracks().forEach(track=>track.stop());return;}
   this.stream=stream;const video=this.preview.nativeElement;video.srcObject=stream;
   await video.play();
   if(stamp!==this.epoch)return;
   const ctx=this.canvas.getContext('2d',{willReadFrequently:true});
   if(!ctx)throw new Error();
   this.scanning=true;this.busy=false;this.render();
   this.zone.runOutsideAngular(()=>{
    let last=0;
    const next=(time:number)=>{
     if(stamp!==this.epoch||!this.scanning)return;
     if(time-last>=140&&video.readyState>=2&&video.videoWidth>0&&video.videoHeight>0){
      last=time;const scale=Math.min(1,640/Math.max(video.videoWidth,video.videoHeight));
      const w=Math.max(1,Math.round(video.videoWidth*scale)),h=Math.max(1,Math.round(video.videoHeight*scale));
      if(this.canvas.width!==w||this.canvas.height!==h){this.canvas.width=w;this.canvas.height=h;}
      try{
       ctx.drawImage(video,0,0,w,h);
       const decoded=decoder(ctx.getImageData(0,0,w,h).data,w,h,{inversionAttempts:'dontInvert'} as const);
       if(decoded){
        const token=decoded.data.trim();
        if(/^[A-Za-z0-9_-]{43}$/.test(token)){this.zone.run(()=>void this.accept(token));return;}
        if(!this.error)this.zone.run(()=>{this.error='attendanceInvalidCode';this.render();});
       }
      }catch{this.zone.run(()=>{this.stop();this.error='attendanceCameraUnavailable';this.render();});return;}
     }
     this.frame=requestAnimationFrame(next);
    };
    this.frame=requestAnimationFrame(next);
   });
  }catch{if(stamp===this.epoch){this.stop();this.error='attendanceCameraUnavailable';this.render();}}
 }
 private async accept(token:string){
  this.stop();this.busy=true;this.error='';this.render();const stamp=this.epoch;
  try{
   await this.api.csrf();
   if(stamp!==this.epoch)return;
   const visit=await this.api.post<CheckIn>('/check-ins/scan',{token});
   if(stamp===this.epoch){this.feedback='attendanceRecorded';this.recorded.emit(visit);}
  }catch(e){if(stamp===this.epoch)this.error=platformError(e);}
  finally{if(stamp===this.epoch){this.busy=false;this.render();}}
 }
 stop(){
  ++this.epoch;cancelAnimationFrame(this.frame);this.frame=0;this.scanning=false;this.busy=false;
  this.stream?.getTracks().forEach(track=>track.stop());this.stream=null;
  if(this.preview)this.preview.nativeElement.srcObject=null;
  this.render();
 }
 useManual(){this.stop();this.manual.emit();}
 @HostListener('document:visibilitychange') visibilityChange(){if(document.hidden&&this.scanning)this.stop();}
 ngOnDestroy(){this.stop();}
}
