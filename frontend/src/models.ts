export interface User {username: string; role: 'OWNER'|'RECEPTION'; displayName: string; gymSlug:string; gymName:string}
export interface Member {id: number; name: string; phone: string; email: string; notes: string; archived: boolean}
export interface Plan {id: number; name: string; durationDays: number; price: number; active: boolean}
export type Status = 'ACTIVE'|'UPCOMING'|'EXPIRED'|'FROZEN'|'CANCELLED';
export interface Membership {id:number; memberId:number; planId:number; startDate:string; endDate:string; status:Status; price:number; paid:number; balance:number}
export interface Payment {id:number; membershipId:number; memberId:number; amount:number; method:'CASH'|'CARD'|'TRANSFER'|'VODAFONE_CASH'; notes:string; paidAt:string}
export interface CheckIn {id:number; memberId:number; checkedInAt:string; voidedAt?:string|null; correctionReason?:string|null; method?:'MANUAL'|'QR'}
export interface Expense {id:number; title:string; category:string; amount:number; date:string; notes:string}
export interface GymClass {id:number; name:string; trainer:string; startsAt:string; capacity:number; booked:number; cancelled:boolean}
export interface Booking {id:number; memberId:number}
export interface Staff {id:number; username:string; displayName:string; role: User['role']; active:boolean}
export interface Dashboard {members:number; activeMemberships:number; checkInsToday:number; revenueThisMonth:number|null; expensesThisMonth:number|null; expiringSoon:Membership[]; paymentsByDay:{date:string;amount:number}[]}
export type View = 'overview'|'members'|'memberships'|'plans'|'checkins'|'finance'|'classes'|'staff'|'billing'|'memberRequests'|'renewals'|'imports';
export type Val = string | number | boolean | null;
export type Form = Record<string,Val>;
export interface Choice {value:Val; label:string}
export interface Field {key:string; label:string; type?:string; options?:Choice[]; required?:boolean; min?:number|string; max?:number|string; maxLength?:number; minLength?:number; step?:string; wide?:boolean; placeholder?:string}
