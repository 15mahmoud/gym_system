import type {Status} from './models';
export interface PublicMemberGym {gymSlug:string;gymName:string;plans:PublicMemberPlan[];passwordEnrollment?:boolean;smsAvailable?:boolean;bookingsEnabled?:boolean}
export interface PublicMemberPlan {id:number;name:string;durationDays:number;price:number}
export interface JoinReceipt {status:"SUBMITTED";reviewCode:string}
export interface CheckInCode {token:string;expiresAt:string}
export interface MemberSession {gymSlug:string;gymName:string;memberId:number|null;name:string;linkStatus:'ACTIVE'|'PENDING_REVIEW'|'REJECTED'}
export interface MemberSubscription {id:number;planId:number;planName:string;startDate:string;endDate:string;status:Status;price:number;paid:number;balance:number}
export type MemberMethod='CASH'|'VODAFONE_CASH';
export type ReviewStatus='PENDING'|'APPROVED'|'REJECTED';
export interface MemberPurchase {id:number;memberId:number;memberName:string;planId:number;planName:string;amount:number;method:MemberMethod;reference:string|null;status:ReviewStatus;createdAt:string}
export interface MemberClass {id:number;name:string;trainer:string;startsAt:string;capacity:number;booked:number;myBookingId:number|null}
export interface MemberLink {id:number;name:string;phone:string;memberId:number|null;status:ReviewStatus;createdAt:string;reviewProofRequired?:boolean}
