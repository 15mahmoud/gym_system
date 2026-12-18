# Member onboarding and check-in release

These are rollout requirements, not a statement that deployment or smoke tests have already passed.

## User journeys and limits

- The gym's public QR identifies its workspace. A visitor's request is not a verified link to an existing member or a paid membership. Reception must verify the person before approving a link or issuing recovery. Do not treat a phone number alone as proof.
- The member's private check-in QR and the public enrollment QR are separate. A check-in still requires staff authorization, validation for the correct gym and a current membership. Keep staff search and manual check-in available if the member has no phone or camera access fails. Neither works offline.
- Classes are optional per gym. Attendance is available independently. A class booking requires coverage on the class date, not simply the day on which a booking request is made.
- An expired membership must not stop the person viewing their own account or requesting renewal. Membership renewals use already-confirmed cash or Vodafone Cash receipts; the platform does not initiate transfers.
- Enable password enrollment only after validation, using `GYM_MEMBER_PASSWORD_ENABLED=true`. This is separate from `GYM_REGISTRATION`, which controls self-service signup for gym owners.
- In-app renewal reminders need member opt-in and a valid gym subscription. The inbox can reconcile due notices when opened even when the hosting process has slept. No SMS, WhatsApp or browser Push is delivered by this release.
- Preserve the operator/tenant boundary. A platform operator may administer the gym's workspace and platform billing without opening its records of individual members. Archive is reversible; never purge records or erase a posted payment during a rollout.

## Test and promotion gates

1. Build from the exact candidate commit. Run the Spring Boot and Angular suites, Flyway against PostgreSQL, then test the real browser flows using two synthetic gyms. Verify enrollment, approval, old-member linking, recovery, expired and pending membership behavior, settings, QR and manual check-ins, duplicate handling, attendance correction, booking-date coverage, renewal reminders, and tenant isolation. Record what did not run.
2. Verify the previous live deployment and its Git revision before uploading. Leave automatic deployment disconnected from the candidate branch. Existing Railway and Neon sessions and domestic payment configuration are not to be recreated for a release.
3. Before changing the live database, obtain a verified recoverable backup and practice recovery separately. Never work against live data for test automation. Confirm there is a rollback deployment and a retained migration owner. The limited web process must not write the Flyway history, create database objects, or start with a migration account.
4. Rehearse all migrations, runtime grants and old-binary compatibility against a clean isolated database. Update live schema only with the scoped migration identity, without patching the Flyway ledger manually, and revoke any temporary access when done. Apply new runtime grants explicitly where required; never broaden public SQL privileges or give the desktop access to tenant member tables.
   The scoped hosted grants are in `deploy/member-checkin/public-runtime-grants.sql`. The private Windows client has separate grants and should never reuse the public role.
5. Promote only after the isolated checks pass. Configure Railway deployment health checks to GET `/healthz` after the candidate endpoint is available. Confirm service health and the public UI without creating real rows or sending messages. Verify the private operator is still denied at the public site, and that enrollment reflects the actual release configuration. Confirm the separate Windows operator client works against the additive schema before upgrading it; preserve its personal login and local secure configuration.
6. If deployment fails, keep the previous app active or roll back the image. Do not rewind a live database over intervening real transactions. For any needed restore, restore to a separate database first and compare.

Useful hosting references: [Railway health checks](https://docs.railway.com/deployments/healthchecks), [Railway deployment actions](https://docs.railway.com/deployments/deployment-actions), [Neon backup and restore](https://neon.com/docs/introduction/branch-restore).
