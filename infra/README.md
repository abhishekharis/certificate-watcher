# AWS deployment (scripts and runbook)

CloudFront is the only public entry point: `/*` is served from a private S3 bucket (single-page app, with a CloudFront
Function for client-side routes), `/api/*` and `/actuator/health` go to one EC2 instance running the backend container,
which talks to a non-public RDS Postgres. Secrets live in SSM Parameter Store, email goes out through the SES API with the
instance role (no SMTP credentials), and GitHub Actions deploys with short-lived OIDC credentials. See
`.github/workflows/deploy.yml` and `deploy/run-backend.sh`.

**Status: built and tested against stubs (dry runs, teardown order, rollback, workflow checks); not yet run against real AWS.**
See `../docs/BLOCKED.md`.

**This is a demonstration stack, not a permanent one.** AWS has no free always-on server or database; the stack costs
roughly $1 a day (about $25-35 a month if left running; estimates, not quotes). Create it, verify it, capture evidence,
and tear it down the same day. For an always-on free link see `../docs/DEPLOY-FREE.md`.

## Prerequisites

- AWS CLI v2, signed in (`aws login` or `aws configure sso`); `aws sts get-caller-identity` must work.
- **Region:** this account sits under an organization policy that only allows `us-east-2` (other regions deny EC2, RDS,
  SSM, ECR and SES). `infra/config.env` already uses it. Check `Billing, Free Tier` for your credits first.
- A budget alert exists before anything is created. `01-budget.sh` creates a $5/month budget with email alerts, but skips
  if the account already has any budget (check that yours covers a monthly cost alert).
- `cp config.env.example config.env` and fill it in (git-ignored).

## Run order

Every script prints each command before running it and supports `DRY_RUN=1` (prints, executes nothing). Run each one as a
dry run first and read the output, then run it for real.

| Script | Creates |
|---|---|
| `00-preflight.sh` | nothing (shows account, region, caller) |
| `01-budget.sh` | `$5` monthly budget with email alerts |
| `02-secrets.sh` | SSM parameters under `/certwatcher/` (random secrets; the admin password is not printed) |
| `03-network-db.sh` | two security groups; RDS Postgres (private, encrypted, newest 16.x on `db.t4g.micro`) |
| `04-ecr-iam-ec2.sh` | ECR repository; least-privilege instance role; Elastic IP; EC2 instance (IMDSv2, no SSH); installs the deploy script |
| `05-s3-cloudfront.sh` | private S3 bucket, origin access control, CloudFront Function, distribution |
| `06-ses.sh` | SES email identity (click the verification link SES emails you) |
| `07-github-oidc.sh` | OIDC provider and the deploy role (only `main` of this repository can assume it) |
| `99-teardown.sh` | deletes everything above in dependency order |
| `inventory.sh` | read-only: lists anything still billable; exits 1 if there is any |

Read the admin password yourself: `aws ssm get-parameter --name /certwatcher/admin-password --with-decryption --query Parameter.Value --output text`.

## First deployment by hand

1. Build and push an image: `docker build -t "$ECR_REPO_URI:manual-1" backend`, `aws ecr get-login-password | docker login --username AWS --password-stdin ${ECR_REPO_URI%%/*}`, `docker push ...`.
2. Start it on the instance: `aws ssm send-command --instance-ids "$INSTANCE_ID" --document-name AWS-RunShellScript --parameters 'commands=["/opt/certwatcher/run-backend.sh manual-1"]'` and poll `aws ssm get-command-invocation` until `Success`. The script waits up to 120 s for health and rolls back to the previous image if the new one never reports UP.
3. Frontend: `cd frontend && npm ci && npm run build`, `aws s3 sync dist "s3://$S3_BUCKET" --delete`, `aws cloudfront create-invalidation --distribution-id "$CF_DISTRIBUTION_ID" --paths '/*'`.
4. Open `https://<cloudfront-domain>`.

After that, `07-github-oidc.sh` prints the `gh variable set` commands; once they are set, every push to `main` deploys
(`deploy.yml` skips itself when `AWS_ROLE_ARN` is not set, so it is inert before setup and after teardown).

## Verification checklist

Run these against the deployed stack and keep the outputs. They check the properties the design depends on.

| Check | Command | Expected |
|---|---|---|
| Database is private | `aws rds describe-db-instances --db-instance-identifier certwatcher-db --query 'DBInstances[0].PubliclyAccessible'` | `false` |
| EC2 only reachable from CloudFront | `aws ec2 describe-security-groups --group-names certwatcher-ec2` | one ingress rule, the CloudFront prefix list, port 80 |
| Database only reachable from EC2 | `aws ec2 describe-security-groups --group-names certwatcher-rds` | one ingress rule, source group `certwatcher-ec2`, port 5432 |
| Direct access is closed | `curl -m 5 http://<elastic-ip>/api/domains` | times out |
| API needs a token | `curl -s -o /dev/null -w '%{http_code}' https://<cf>/api/domains` | `401` |
| API errors are not HTML | an authenticated `DELETE https://<cf>/api/domains/99999999` | JSON `404` |
| Deep links work | `curl -s https://<cf>/some/deep/link` | the app's HTML |
| No cache / no error pages | `aws cloudfront get-distribution-config --id <id>` | `/api/*` uses Managed-CachingDisabled; no `CustomErrorResponses` |
| Secrets are encrypted | `aws ssm get-parameter --name /certwatcher/jwt-secret` (no `--with-decryption`) | ciphertext |
| Rollback works | run `/opt/certwatcher/run-backend.sh no-such-tag` through SSM | fails, site still `UP`, `/certwatcher/image-tag` unchanged |

Evidence from a real run is stored in `../docs/media/aws/` once it has been done (see `../docs/BLOCKED.md`).

## Operations

- **Rotate a secret:** `aws ssm put-parameter --name /certwatcher/<name> --type SecureString --overwrite --value file://<file>`, then redeploy (`run-backend.sh <current tag>`).
- **Roll back by hand:** `run-backend.sh <previous tag>` (the previous tag is in `/certwatcher/image-tag-previous`).
- **Known limit:** CloudFront reaches the instance over plain HTTP inside AWS (a public certificate needs a domain). A custom domain with ACM removes it. The instance only accepts CloudFront traffic and rejects requests without the secret `X-Origin-Verify` header.

## Teardown

```bash
DRY_RUN=1 infra/99-teardown.sh       # read what it will delete
infra/99-teardown.sh                 # asks you to type each resource name (ASSUME_YES=1 skips the questions)
infra/inventory.sh                   # must exit 0: nothing billable left
gh variable delete AWS_ROLE_ARN --repo <owner/repo>   # and the other variables 07-github-oidc.sh printed
```

CloudFront takes several minutes to disable before it can be deleted; the script waits. The shared GitHub OIDC provider and
any budget are left alone, and an SES identity is deleted only if `06-ses.sh` created it. The script refuses to run if your
AWS credentials belong to a different account than the saved state, ends by running `inventory.sh` and exits with its
result (0 clean, 1 something left, 2 could not tell, for example expired credentials). Deleting the database skips the
final snapshot, so its data is gone.
