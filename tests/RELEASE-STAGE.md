# NadiOrbit member onboarding and attendance release gate

Use synthetic records in an isolated production-profile application and disposable
PostgreSQL only. A staging success is not proof of deployed configuration or
capacity. Do not load-test the live project, enter actual phone numbers, or enable
an SMS provider while running this gate.

## Reproduce

Requirements: Java 21, Python 3 with Cairo timezone data, curl, OpenSSL 3, a
PostgreSQL server installation, and matching-or-newer PostgreSQL client tools.
Build the current published commit and candidate separately, including their
Angular distributions if not embedded in the respective jars.

```bash
PG_SERVER_BIN=/path/to/postgres/bin \
PG_CLIENT_BIN=/path/to/current/postgres/bin \
QA_BASELINE_WEB_DIST=/path/to/baseline/frontend/dist/gymdesk/browser \
QA_WEB_DIST=/path/to/candidate/frontend/dist/gymdesk/browser \
tests/release_stage.sh upgrade /path/to/baseline.jar /path/to/candidate.jar
```

Use `baseline` instead of `upgrade` to exercise the unmodified source only,
with the baseline jar in both argument positions. Optional `PG_SERVER_SHARE`
sets the PostgreSQL share directory for bundled servers. The harness never
accepts a remote server URL or an existing database. It creates two local
databases, generates disposable credentials, uses only loopback listeners, and
removes the working directory afterward. A retained synthetic workspace can
be requested with `QA_KEEP_TMP=1`; do not share its files unreviewed.
Set `QA_CADDY` to a local Caddy binary and `QA_BROWSER_COMMAND` to an
executable test wrapper to run Chromium against a real HTTPS instance
inside the same loopback environment. The wrapper receives the path to
a temporary JSON fixture with an HTTPS `localhost` URL and synthetic owner
login. The local proxy sets the expected staging Host upstream. Do not point
the wrapper at a live URL.

The production-profile stage first starts V5 with synthetic fixtures and verifies
operator MFA, secure cookies, host separation, absence of live SMS/checkout, and
preview-only import. It then migrates the exact source database, applies the
candidate's public and operator grant SQL separately, verifies the old fixture,
and exercises the candidate with two accounts: the public runtime cannot write
the migration ledger, and the desktop-scope operator does not get member-table
access. A separately encrypted dump is verified, restored into a second local
database, reconciled for key table row counts, and the restored application is
started against it to verify the original owner and data. Local rehearsal's
ephemeral encryption recipient is not a production backup key.

## Release acceptance

| Journey | Acceptance |
| --- | --- |
| Existing and new member | Public gym QR opens correct tenant; no SMS prompt in password mode; pending credentials do not unlock a membership; front desk confirmation binds an existing member once or admits a new record. |
| Recovery | Only authorized staff issue an in-person handoff; the link is short-lived, consumed once, and doesn't sign anyone in by itself; previous authenticated member session is no longer valid after reset. |
| Attendance | Existing reception search remains usable; a live member's personal QR records the same visit as manual check-in; rapid concurrent scans do not register twice; a correction keeps evidence and allows the corrected visit to be recorded. |
| Classes | Each gym controls whether it offers booking; membership covers the class date, not only the booking date; disabled booking doesn't disable attendance. |
| Expiry | Member remains able to see and renew an expired account; attendance and future bookings remain blocked until a valid subscription exists; staff cannot renew solely by resetting a password. |
| Renewals | Cairo dates; member opt-in; at most one notification of each kind for an expiry; no external WhatsApp or SMS claim; inbox reconciliation when the host skips its regular run. |
| Gym/role boundaries | Public hostname does not expose platform admin; owner alone has lifecycle controls for members, reception keeps check-in; public runtime and private operator have independent least-privilege grants; operator archives/renames gyms without accessing member records; no actual record deletion during tests. |
| Mobile and Arabic | Android/Chromium and iOS/Safari actual device camera permission and scan, scrolling at phone widths, Arabic RTL, English LTR, correct gym name on signup, and no untranslated failure text. Record failures and ensure manual fallback. |
| Remaining operational gates | Hosted scheduler and deployed response check; exact commit on GitHub and release host; growth metrics, backup restore (including hosted engine major and approved credentials), encrypted recovery-key custody, and rollback owner agreed. No live migration if backup or least-privilege gate has not passed. |
