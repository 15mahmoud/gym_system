import { inject, Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { translate } from './i18n';
export interface PlatformPlan {id:number;nameAr:string;nameEn:string;descriptionAr:string;descriptionEn:string;monthlyPrice:number;yearlyPrice:number;active:boolean}
export type Period='MONTHLY'|'YEARLY';
export type Method='CARD'|'WALLET'|'BANK_TRANSFER';
export type PlatformStatus='TRIAL'|'ACTIVE'|'EXPIRED'|'SUSPENDED'|'LEGACY'|'ARCHIVED';
export type OfflineMethod='CASH'|'VODAFONE_CASH';
export interface PlatformPayment {id:number;gymSlug:string;gymName:string;planId:number;planNameAr:string;planNameEn:string;period:Period;method:Method|OfflineMethod;status:'PAID'|'PENDING'|'REJECTED';amount:number;reference:string|null;createdAt:string;reviewedAt:string|null}
export interface Billing {status:PlatformStatus;planId:number|null;period:Period|null;trialEndsOn:string|null;paidThrough:string|null;suspended:boolean;canOperate:boolean;payments:PlatformPayment[]}
export interface Operator {username:string;displayName:string;role:'PLATFORM_ADMIN'}
export interface OperatorStats {gyms:number;trials:number;active:number;expired:number;suspended:number;pendingTransfers:number;revenueThisMonth:number}
export interface PlatformGym {gymSlug:string;gymName:string;status:PlatformStatus;planId:number|null;trialEndsOn:string|null;paidThrough:string|null;suspended:boolean;canOperate:boolean;archived?:boolean}
export type Lang='ar'|'en';
@Injectable({providedIn:'root'})
export class PlatformApi {
 private http=inject(HttpClient);
 get<T>(path:string){return firstValueFrom(this.http.get<T>('/api'+path));}
 post<T>(path:string,body:object={}){return firstValueFrom(this.http.post<T>('/api'+path,body));}
 put<T>(path:string,body:object){return firstValueFrom(this.http.put<T>('/api'+path,body));}
  blob(path:string){return firstValueFrom(this.http.get('/api'+path,{responseType:'blob'}));}
 delete<T>(path:string){return firstValueFrom(this.http.delete<T>('/api'+path));}
 csrf(){return this.get('/auth/csrf');}
}
export function platformError(e:unknown){
 if(!(e instanceof HttpErrorResponse))return 'error';
 const code=typeof e.error?.code==='string'?e.error.code:'';
 if(code&&translate('en',code)!==code)return code;
 if(e.status===0||(e.status>=502&&e.status<=504))return 'offline';
 if(e.status===401)return 'UNAUTHENTICATED';
 if(e.status===403)return 'FORBIDDEN';
 if(e.status===404)return 'NOT_FOUND';
 if(e.status===400)return 'invalid';
 return 'error';
}
export function platformCurrency(lang:Lang,value:number|null|undefined){return value===null||value===undefined?'—':new Intl.NumberFormat(lang==='ar'?'ar-EG':'en-GB',{style:'currency',currency:'EGP',maximumFractionDigits:2,minimumFractionDigits:0}).format(value);}
export function platformDate(lang:Lang,value:string|null|undefined){
 if(!value)return '—';const d=new Date(value.length===10?value+'T12:00:00Z':value);if(isNaN(d.valueOf()))return '—';
 return new Intl.DateTimeFormat(lang==='ar'?'ar-EG':'en-GB',{dateStyle:'medium',timeZone:'Africa/Cairo'}).format(d);
}
