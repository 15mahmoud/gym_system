# GymDesk API contract (local)
All requests start at /api. Relative URLs; JSON, dates yyyy-MM-dd gym timezone Africa/Cairo; timestamps ISO (classes use local date-time yyyy-MM-ddTHH:mm). Numeric IDs and decimal EGP amounts. All authenticated records are scoped to the gym on the current session; never accept a tenant identifier for business endpoints. An out-of-tenant object ID returns 404. GET collections return bare arrays. Mutation returns updated object unless noted. Errors JSON {message,code} when possible (standard 401 / 403 / 404 / 409 / 400). No secrets in responses.
## Auth
- GET /auth/csrf -> {token} and XSRF-TOKEN cookie usable via X-XSRF-TOKEN on unsafe methods. GET after login if token rotated. POST /auth/login JSON {gymSlug,username,password} -> {username,role,displayName,gymSlug,gymName}; session cookie. GET /auth/me -> same or 401. POST /auth/logout -> 204. POST /auth/register {gymName,gymSlug,username,displayName,password} creates the gym and first OWNER, signs them in, and returns the same DTO. Gym slugs are globally unique. Default demo gym slugs iron-house and pulse-studio, owner / GymDeskOwner!2026, reception / GymDeskDesk!2026. Roles exactly OWNER, RECEPTION.
## Records
- GET /members, POST /members, PUT /members/{id}: {id,name,phone,email,notes,archived}. POST /members/{id}/archive and /restore, empty body. Member search can be client-side.
- GET /plans, POST /plans, PUT /plans/{id}: {id,name,durationDays,price,active}.
- GET /memberships, POST /memberships accepts {memberId,planId,startDate}; returns {id,memberId,planId,startDate,endDate,status,price,paid,balance} status ACTIVE/UPCOMING/EXPIRED/FROZEN/CANCELLED. Create also handles renew by explicit startDate, prohibit overlapping. POST /memberships/{id}/freeze, /resume, /cancel (empty JSON). On resume extend dates by days paused as appropriate.
- GET /payments, POST /payments accepts {membershipId,amount,method,notes}; returns {id,membershipId,memberId,amount,method,notes,paidAt}; method CASH/CARD/TRANSFER. No external collection.
- GET /check-ins, POST /check-ins accepts {memberId}; returns {id,memberId,checkedInAt}; validate active membership and avoid duplicate per day.
- GET /expenses, POST /expenses accepts {title,category,amount,date,notes}; returns {id,title,category,amount,date,notes}; owner only.
- GET /classes, POST /classes, PUT /classes/{id} {id,name,trainer,startsAt,capacity,booked,cancelled}. POST /classes/{id}/cancel. GET /classes/{id}/bookings -> [{id,memberId}], POST accepts {memberId}, DELETE /classes/{id}/bookings/{bookingId} -> 204. Capacity, cancellation and duplicate validation. Class edits owner-only if needed, desk may book.
- GET /dashboard -> {members,activeMemberships,checkInsToday,revenueThisMonth,expensesThisMonth,expiringSoon,paymentsByDay}. Counts numeric, expiringSoon array of membership DTOs (7 days), paymentsByDay [{date,amount}] for last seven days. Reception financial aggregates null/empty. Owner can export collections client-side.
- Optional owner only GET /staff -> [{id,username,displayName,role,active}], POST /staff accepts {username,displayName,role,password}, PUT /staff/{id} accepts {displayName,role,active,password?} never include passwords in response. Guard against disabling/degrading last owner. Let root know if not implemented.

## Visit and booking controls

The authenticated member can request a private one-time visit code using
`POST /member/check-in-code`; the API returns the short-lived token and expiry.
Reception submits it to `POST /check-ins/scan` with `{token}`. Manual check-in remains
`POST /check-ins` with `{memberId}`. Both check entitlement at the correct gym
and record at most one active daily visit per member.
Only an owner can correct an entry with `POST /check-ins/{id}/void` and a reason;
the voided record is retained and is not counted as attendance.

`GET /gym-settings` returns `{bookingsEnabled}`; only an owner can update it.
Bookings require a valid membership covering the Cairo calendar day of the class,
independently of whether the member can attend today. Record editing and
archive/restore do not erase historical visits or payment records.
