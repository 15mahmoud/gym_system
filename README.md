# NadiOrbit 1.2.0

NadiOrbit is a bilingual gym management platform in Arabic and English. Each gym has its own workspace, accounts, and data. A separate operator portal manages the platform itself.

## Run on Windows

- **New installation:** Extract `NadiOrbit-Windows.zip` into an empty folder and run `Start-NadiOrbit.cmd`. Java 21 is required. Open [http://127.0.0.1:8082](http://127.0.0.1:8082) on the same computer. Do not expose this local port to the internet.
- **Upgrade an existing installation:** Run `scripts/Upgrade-NadiOrbit.ps1` with the verified archives for the previous and new versions. The script makes a backup while the app is stopped, refuses to overwrite unexpected local changes, and preserves the existing database. Do not extract a new release over a running installation.
- **Local vs. hosted data:** The Windows installation uses H2 in `run/data`. Hosted deployments use PostgreSQL with Flyway. Moving real data from H2 to PostgreSQL requires a separate migration and data reconciliation; changing the connection URL does not transfer records. Keep local test accounts and fixtures out of hosted databases.

## What each role can do

| Role | Capabilities |
| --- | --- |
| Gym owner | Manage membership plans, preview and confirm CSV or XLSX imports, and configure renewal reminders. |
| Reception staff | Manage member requests, confirm receipt of external payments, and record renewal follow-ups. Staff cannot import members or change reminder settings. |
| Member | Register through a gym's link or QR code, pick a plan, book classes after activation, and opt in to in-app renewal reminders. |
| Platform operator | Manage gyms, platform plans, and platform payments through a separate portal. Hosted operator access requires a dedicated hostname and multi-factor authentication. |

## What's new in 1.2.0

- **Member imports:** Preview and validate a CSV or XLSX file before saving anything. Fix validation errors before committing an import. Imported paid balances are opening balances, not revenue collected during the current period.
- **Renewals:** See memberships that are expiring soon, expired, pending, or renewed. Members who opt in can receive an in-app reminder before expiration and on the expiration date, without duplicates.
- **Manual payments:** Record cash or Vodafone Cash payments after confirming receipt. NadiOrbit does not initiate transfers or offer an online checkout unless a payment provider is configured.

## Build from source

Use Java 21 for the backend and Node.js 24 for the frontend.

```sh
cd backend
./mvnw verify
cd ../frontend
npm ci
npm run build
```

On Windows, use `mvnw.cmd verify` in the `backend` directory instead. From the repository root, run `python scripts/package.py` to build the release archives after building both components. Test-only settings are not for production.

## Deployment

- [Deployment guide](DEPLOYMENT.md): public and operator hostnames, TLS, PostgreSQL, backups, protected operator access, and SMS setup.
- [Payments and launch](PAYMENTS-AND-LAUNCH.md): the current manual payment process and requirements for a future payment integration.
- [Test report](TEST-REPORT.md): verification results and fixes.

Renewal reminders are in-app only. Real member SMS sign-in requires a configured SMS provider and verification on the hosted deployment before opening member registration to the public.
