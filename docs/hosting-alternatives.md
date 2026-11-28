# Hosting the demo: cost decision and free alternatives

Written 2026-11-11. Status: **decided to do a one-day AWS demo (screenshots + screen recording), tear it down, and decide
on a free always-on host afterwards.** Free-tier terms change often and most figures below come from third-party blogs:
verify on the providers' own pages before relying on them.

## Why AWS is not $0

AWS has no free always-on server or Postgres. EC2 and RDS are billed, or paid from credits. A permanent version of the
Plan 2 stack costs roughly **$25-35 a month** (RDS `db.t4g.micro` + storage about $14; EC2 `t3.micro`, its disk and the
public IPv4 about $11). These are estimates, not verified quotes. S3, CloudFront, SSM parameters, IAM, budgets and SES at
demo volume are effectively free. Rewriting the app for Lambda + DynamoDB would be free but would discard the
Postgres/JPA work that is the point of the project.

## Decision

1. **Now:** run the AWS stack for about a day (roughly $1/day while up), verify everything, capture screenshots and a
   screen recording, then run `infra/99-teardown.sh` the same day. The budget alert guards against forgetting.
2. **Later:** pick a free always-on host so a recruiter can use the app (below).
3. Without any deployment, a visitor can only read the repo or clone it and run `docker compose up --build` locally;
   there is no link to click.

## Free databases (they replace only RDS, not the backend or frontend)

| Service | Fits this app? | Notes |
|---|---|---|
| Neon (Postgres) | Yes | Real Postgres. Scales to zero after ~5 min idle, so the first connection after idle is slow and can fail; use pool retry settings, and Flyway must use the direct (not pooled) connection. |
| Supabase (Postgres) | Yes, riskier | Pauses after a week of inactivity and needs a manual unpause. |
| Turso (SQLite) | No | Schema, Flyway and JPA mapping would need rewriting. |
| MongoDB Atlas | No | Throws away the relational/JPA story. |

## Is a GitHub Actions cron enough for the daily check?

Yes, with a sleeping backend. Plan 1 already runs a startup catch-up (checks every domain with no result in the last 24 h),
so a daily scheduled workflow that just pings the site wakes the backend, which then checks stale domains and sends alerts,
with no new code. Caveats: scheduled runs can be late; GitHub disables scheduled workflows after 60 days without repo
activity on public repos; do not ping every few minutes to keep it warm. With a sleeping backend plus a sleeping Neon
database, a visitor's first request can take a minute or more.

## Always-free VMs (recommended: one VM running the existing Docker Compose)

An always-on VM means no cold starts, the 06:00 `@Scheduled` job works natively, and Postgres can live on the same machine
(Neon not needed).

**Google Cloud `e2-micro`** (recommended)
- Always free only in `us-west1`, `us-central1`, `us-east1`; 30 GB-months of *standard* persistent disk.
- Free outbound traffic is only 1 GB/month (enough for a demo; overage is billed).
- 1 GB RAM: tight but workable with swap, a capped Java heap and a small Postgres.
- Snapshots and non-standard disks are billed. **Unverified:** whether the VM's public IPv4 address is billed (AWS charges
  about $3.60/month; Google announced similar charges in 2024). Check the billing estimate before launching.
- Needs a card, and the account must be upgraded out of the trial for the always-free allowance to continue. Set a budget
  alert first.

**Oracle Cloud Always Free** (backup option)
- Ampere A1 allowance is disputed: Oracle's docs show 4 OCPU / 24 GB, several 2026 reports say it was cut to 2 OCPU / 12 GB.
  200 GB block storage.
- "Out of host capacity" when creating the free ARM VM is the most common obstacle (retry scripts exist).
- **Main risk:** instances can be reclaimed if idle for 7 days (under 20% CPU, network and memory). A quiet demo app fits that
  description. This comes from a third-party blog, not Oracle's page.

**Free email without SES:** Brevo reportedly offers 300 emails/day on SMTP with no card; the existing `SmtpAlertSender` works
with just configuration. Resend (about 100/day, 3,000/month) needs a verified domain to send from a custom address.

**Free app hosts** (Render, etc.) sleep when idle and do not fit the daily 06:00 job unless paired with the cron-ping approach.

## Short plan for the free VM (about 3-4 hours; a detailed plan to be written when we proceed)

1. Production Compose file: backend + Postgres + Caddy (free HTTPS); env-file secrets; memory limits; Brevo SMTP settings.
2. Create the VM (Google `e2-micro`, `us-central1`); firewall open on 80/443 only. The user does the console steps and
   approves each one.
3. Host setup: swap, Docker, a free DuckDNS name pointing at the VM, Caddy.
4. Deploy from GitHub Actions: images to GitHub's free container registry (ghcr.io), deploy over SSH with a dedicated key.
5. Verify (login, add a domain, email arrives, the 06:00 job runs), then put the live link in the README.

What it does not show: AWS skills. That is why the one-day AWS run still matters.

## Sources

- [Oracle: Always Free Resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/resourceref.htm)
- [Linuxiac: Oracle cuts free-tier Ampere A1 resources in half](https://linuxiac.com/?p=214114)
- [OCI Always Free compute: entitlements, usage and reclamation rules](https://oracommit.blogspot.com/2026/02/understanding-oci-always-free-compute.html)
- [Dev.to: catching a free ARM server despite "out of host capacity"](https://dev.to/alexpua/how-i-stopped-fighting-oracles-out-of-host-capacity-and-let-a-script-catch-a-free-arm-server-for-41a6)
- [Google Cloud: Compute Engine free tier](https://cloud.google.com/free/docs/compute-getting-started)
- [SendLayer: free SMTP servers compared](https://sendlayer.com/blog/best-free-smtp-servers/)
