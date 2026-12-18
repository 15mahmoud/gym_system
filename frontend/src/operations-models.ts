export interface ImportRow {line:number;name:string|null;phone:string|null;email:string|null;plan:string|null;startDate:string|null;endDate:string|null;price:number|null;paid:number|null;errors:string[]}
export interface ImportPreview {token:string|null;expiresInSeconds:number;total:number;valid:number;invalid:number;rows:ImportRow[]}
export interface ImportResult {createdMembers:number;createdMemberships:number}
export type RenewalStatus='EXPIRING'|'EXPIRED'|'PENDING'|'RENEWED';
export interface RenewalRow {membershipId:number;memberId:number;memberName:string;phone:string;endDate:string;status:RenewalStatus;lastContactAt:string|null;reminderOptIn:boolean}
export interface RenewalSummary {asOf:string;windowDays:number;counts:{expiring:number;expired:number;pending:number;renewed:number};items:RenewalRow[]}
export interface RenewalSettings {enabled:boolean;daysBefore:number;notifyOnExpiry:boolean}
export interface NotificationPreferences {renewalOptIn:boolean}
export interface MemberNotification {id:number;kind:'BEFORE_EXPIRY'|'EXPIRY';endDate:string;createdAt:string;readAt:string|null}
