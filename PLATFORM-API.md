# NadiOrbit v2: SaaS billing and operator API
All paths below start at /api. Normal gym flows and DTOs remain as in API.md. Gym membership and payment records never mix with platform plans/payment records. Currency EGP, amount JSON number, dates ISO yyyy-MM-dd, Egypt time. Requests use session and Angular X-XSRF-TOKEN. GET /auth/csrf before changing authentication and after if token rotated.
## Public
GET /platform/plans -> [{id,nameAr,nameEn,descriptionAr,descriptionEn,monthlyPrice,yearlyPrice,active}]; returns active plans. Backend calculates totals; demo prices only. 14-day trial on new gym creation without a card; preserve existing gyms on upgrade.
GET /platform/payment-options -> {demo,methods}; methods are CARD,WALLET,BANK_TRANSFER. Demo false must not process fake checkout or request card details.
## Gym owner billing
GET /platform/billing -> {status,planId,period,trialEndsOn,paidThrough,suspended,canOperate,payments}; status TRIAL/ACTIVE/EXPIRED/SUSPENDED/LEGACY, period MONTHLY/YEARLY or null. Unknown dates/plan null. payments array of PaymentDto. Gym derived from existing OWNER session.
POST /platform/billing/checkout {planId,period,method,reference?,requestId} -> PaymentDto; use idempotency by gym + requestId. CARD/WALLET simulate success without card numbers or OTP. BANK_TRANSFER creates pending, optional fictional reference; no real bank instructions. Operator must review.
PaymentDto {id,gymSlug,gymName,planId,planNameAr,planNameEn,period,method,status,amount,reference,createdAt,reviewedAt}; payment status PAID/PENDING/REJECTED. Keep price/details history as of checkout.
## Platform operator
POST /platform/auth/login {username,password} -> {username,displayName,role:"PLATFORM_ADMIN"}; GET /platform/auth/me same or 401; POST /platform/auth/logout 204. Local demo credentials only when demo: platform / OrbitAdmin!2026. Independent platform and owner authentication contexts. Never confer operator just because a user is a gym owner. Never grant operator access to member data.
GET /platform/admin/dashboard -> {gyms,trials,active,expired,suspended,pendingTransfers,revenueThisMonth}; counts and EGP of platform SaaS only.
GET /platform/admin/gyms -> [{gymSlug,gymName,status,planId,trialEndsOn,paidThrough,suspended,canOperate}]; POST /platform/admin/gyms/{gymSlug}/suspend and /restore -> same DTO, no member data.
GET /platform/admin/plans -> all plans; POST /platform/admin/plans and PUT /platform/admin/plans/{id} accept {nameAr,nameEn,descriptionAr,descriptionEn,monthlyPrice,yearlyPrice,active}; return plan DTO.
GET /platform/admin/payments -> [PaymentDto]; POST /platform/admin/payments/{id}/approve and /reject (empty object) -> PaymentDto. Only pending bank transfers eligible; no double credit; payment never removes suspension.
## Rules
Do not trust tenant request inputs. Expired or suspended gym core writes return 403 via SUBSCRIPTION_REQUIRED or GYM_SUSPENDED. Auth, billing and operator review remain accessible. Preserve own read/export where possible. Production no real gateway configured and no real payment credentials collected.

## Offline payments already received
POST /platform/admin/payments/manual {gymSlug,planId,period,method,reference?,requestId} -> PaymentDto PAID.
This is not checkout. Only the platform operator may record money already confirmed outside the product. CASH and VODAFONE_CASH are allowed; platform computes the price, stores a ledger entry, and activates/extends the selected gym once. No external side effects and no card or wallet account data. An optional short receipt reference (for example, the last six digits) is not proof of receipt. Do not enter a card, wallet or account number. Duplicate requests are idempotent; recording a payment never lifts a separate suspension.
Gym member payments still use /payments, whose allowed methods now include VODAFONE_CASH for money already received by the gym. These receipts affect only that gym's ledger and are never platform revenue.
POST /platform/admin/gyms accepts {gymName,gymSlug,username,displayName,password} and returns the gym summary (HTTP 201, never includes the initial password). Only the platform operator may provision a gym this way, and the request does not record payment. The operator can then record an offline payment. This local provisioning flow does not send invitations.

## Workspace lifecycle
The separate private operator may rename a gym via `PUT /platform/admin/gyms/{slug}` and archive or unarchive it via `POST /platform/admin/gyms/{slug}/archive` or `/unarchive` with a reason. Archiving blocks workspace sign-in and operations without erasing tenant data or platform charges. Unarchiving does not clear any separate suspension or change billing dates. Creation and lifecycle writes append audit events. There is no destructive delete endpoint.
