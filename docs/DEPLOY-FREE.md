# Free always-on hosting on one VM

Everything the repository can do for this is already built and tested: the production Compose stack
(`deploy/free-vm/`), the VM setup and deploy scripts, and the `Deploy to free VM` workflow. What is left needs a person,
because it involves an account, a card and a few clicks. Budget about **30 minutes**.

The stack: Postgres + backend + Caddy (HTTPS and the single-page app) on one VM, about 690 MB of memory in total,
alerts sent through plain SMTP. The daily 06:00 job runs inside the backend, so the VM must stay on; that is the point
of an always-free VM rather than a sleeping app host.

Free-tier terms change. Check the provider's own pages before you rely on any figure here.

## 1. Create the VM (Google Cloud `e2-micro`, recommended)

1. Create a Google Cloud account and project; enable billing (a card is required). **Set a budget alert first**
   (Billing, Budgets & alerts, for example $1).
2. Compute Engine, create an instance: machine type `e2-micro`; region **`us-central1`** (always free only in
   `us-west1`, `us-central1` and `us-east1`); boot disk **Standard persistent disk**, 30 GB, Debian 12; allow HTTP and
   HTTPS traffic.
3. Look at the monthly cost estimate shown on the create page. It should be $0. **Unverified:** Google may bill the VM's
   external IPv4 address (AWS charges about $3.60 a month for its equivalent). If the estimate is not $0, decide
   whether you accept it, or use Oracle Cloud Always Free instead (the same scripts work on any Debian/Ubuntu VM).
4. Note the VM's external IP, for example `34.1.2.3`.

## 2. Prepare the VM

```bash
# from your computer, copy the setup script and run it as root on the VM (use the browser SSH button or gcloud)
sudo bash setup-vm.sh          # swap, Docker, a `deploy` user, firewall for 22/80/443
```

Make a deploy key on your computer and authorise it:

```bash
ssh-keygen -t ed25519 -f certwatcher_deploy -N ""
# append certwatcher_deploy.pub to /home/deploy/.ssh/authorized_keys on the VM
```

## 3. A name for the VM

Use `34-1-2-3.sslip.io` (your IP with dashes). It needs no account and Caddy gets a Let's Encrypt certificate for it.
If certificate issuance is rate-limited (sslip.io is shared), create a free DuckDNS name pointing at the IP instead.

## 4. Free outgoing email (Brevo)

Create a Brevo account (the free plan reportedly allows 300 emails a day with no card), verify the address you will send
from, and create an SMTP key. Gmail SMTP with an app password also works.

## 5. Configure the VM

Create `/opt/certwatcher/.env` on the VM from `deploy/free-vm/.env.example` (`chmod 600`): the domain from step 3, strong
random values for `DB_PASSWORD`, `APP_JWT_SECRET` (32+ characters) and `APP_ADMIN_PASSWORD`, your admin email, and the
SMTP settings from step 4.

## 6. Connect GitHub Actions

In the repository settings, add:

| Kind | Name | Value |
|---|---|---|
| Secret | `VM_SSH_KEY` | the contents of `certwatcher_deploy` (private key) |
| Variable | `VM_HOST` | the VM's IP |
| Variable | `VM_DOMAIN` | the name from step 3 |
| Variable | `VM_HOST_KEY` | the output of `ssh-keyscan -t ed25519 <ip>` |

Then open Actions, `Deploy to free VM`, **Run workflow**. Later pushes to `main` deploy automatically; a release that
fails its health check rolls back to the previous one.

## 7. Check it

Open `https://<your-name>`, sign in with the admin email and password from the `.env` file, add a domain, and confirm the
status appears. To test email, add a domain whose certificate expires within 30 days, or look at the backend logs
(`docker compose logs backend`) for send errors.

## Costs and risks

- Expected cost: $0 inside the always-free allowance (30 GB standard disk, 1 GB outbound traffic a month). Snapshots,
  other disk types and extra traffic are billed.
- A 1 GB VM is tight. The containers are capped at about 690 MB in total and the VM gets 2 GB of swap; check
  `docker stats` after the first day.
- The database lives in a Docker volume on the VM's disk. Back it up if the data matters
  (`docker compose exec postgres pg_dump -U certwatcher certwatcher > backup.sql`).
