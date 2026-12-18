# Release update policy
This is an incremental continuation of NadiOrbit v3, not a replacement implementation.
- Preserve the existing app data and verified public/operator boundaries. Preview imported files before writing. A production HTTPS deployment uses restricted PostgreSQL runtime permissions and private operator access with MFA.
- Opening balances never enter the current-period receipts ledger. The manually attested cash/Vodafone process remains valid and auditable. Disable all mock checkout controls in customer-facing pages rather than rebrand them as working.
- Renewal reminders run inside the product, are consented and deduplicated, and do not send SMS or WhatsApp after a test or installation. Public rollout and external provider credentials are separate steps.
- A Windows update must preserve existing database files. Never overwrite a live or arbitrary existing database. Check old artifacts and process ownership, retain a rollback backup, verify the upgraded runtime and versions, and explain any prerequisite before servicing local live data. Do not publish automatically.
