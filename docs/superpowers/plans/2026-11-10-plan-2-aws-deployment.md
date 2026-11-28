# Certificate Expiry Watcher — Plan 2: AWS Deployment

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deploy the Plan 1 application to AWS (EC2 backend, RDS Postgres, S3 + CloudFront frontend, SES email, SSM secrets) with a GitHub Actions CD pipeline, reachable on the default `*.cloudfront.net` URL.

**Architecture:** CloudFront is the only public entry point: `/*` is served from a private S3 bucket (SPA), `/api/*` and `/actuator/health` go to one EC2 instance running the backend container, which talks to a non-public RDS instance. Secrets live in SSM Parameter Store; the instance role (no stored keys) reads them and sends mail through the SES API. GitHub Actions authenticates with OIDC (no long-lived keys) and deploys over SSM Run Command (no SSH).

**Tech Stack:** AWS CLI v2 (bash scripts in `infra/`), EC2 (Amazon Linux 2023, Docker), RDS PostgreSQL 16, S3, CloudFront (+ a CloudFront Function), ECR, SSM Parameter Store + Run Command, SES v2, IAM/OIDC, AWS SDK for Java v2 (`sesv2`), GitHub Actions, Node built-in test runner, plain-bash tests with stubbed commands.

**Spec:** `docs/superpowers/specs/2026-11-10-certificate-watcher-design.md` (sections 10, 11, 13). Builds on Plan 1 (`docs/superpowers/plans/2026-11-10-plan-1-application-and-ci.md`); start from a branch that contains Plan 1's code (PR #1 merged, or stacked on `feature/plan-1-application`).

## Global Constraints

- **No AWS resource is created, changed or deleted without the user's approval of the exact commands.** Every infra script supports `DRY_RUN=1` (prints each `aws` call, executes none). The executor shows the dry-run output, waits for approval, then runs it for real. Never run a script with real credentials unattended.
- The **first** AWS step is a billing budget with an email alert at **$5**; before it, check free-tier status (Billing → Free Tier). Credit amounts are unverified (reported $100–$200); EC2 and RDS are the main cost; EC2 + RDS ≈ $25–35/month after credits (unverified estimate). `infra/README.md` carries a teardown checklist.
- Region is one variable (`AWS_REGION` in `infra/config.env`, default `us-east-1`); SES, EC2, RDS and the ECR repo are in it.
- **EC2**: `t3.micro` if the console marks it free-tier eligible in the region, else `t3.small`; Amazon Linux 2023; container heap limit `-Xmx512m`. **RDS**: PostgreSQL 16, `db.t4g.micro`, single-AZ, 20 GB gp3, `--no-publicly-accessible`, reachable only from the EC2 security group, SSL required (JDBC URL ends `?sslmode=require`).
- **S3**: private bucket (Block Public Access on) behind CloudFront with Origin Access Control. **CloudFront**: default `*.cloudfront.net` certificate, `/api/*` → EC2 origin, no custom domain.
- **Origin protection**: EC2 security group allows port 80 only from the CloudFront managed prefix list `com.amazonaws.global.cloudfront.origin-facing`; CloudFront adds a secret `X-Origin-Verify` header and the backend rejects `/api/**` requests without it. CloudFront → EC2 is plain HTTP inside AWS (known limit; fix = custom domain + ACM, post-MVP).
- **Secrets** are SSM Parameter Store SecureStrings under `/certwatcher/` (`jwt-secret`, `db-password`, `admin-password`, `origin-verify`); non-secret String params: `admin-email`, `db-host`, `image-tag`, `image-tag-previous`. Secrets are never committed, never echoed, never put in `user-data` or workflow logs (no `set -x`).
- **Instance role**: least privilege — `AmazonSSMManagedInstanceCore`, `ssm:GetParameter(s)` on `/certwatcher/*`, `ses:SendEmail` on the verified identity only, ECR read on the one repository.
- **Email**: SES in sandbox mode with the admin address verified (sender and recipient are the same address). Production mail uses an `AlertSender` implementation that calls the SES API with the instance role; **no SMTP credentials are stored anywhere**. Active under Spring profile `aws`; the `local` profile and its dev secrets are never used in AWS.
- **CD**: GitHub OIDC role restricted to this repository's `main` branch; ECR image tagged with the commit SHA; deploy through SSM Run Command; frontend via `aws s3 sync --delete` + CloudFront invalidation `/*`; the **first deploy is manual** (Task 7), automation is enabled only after it works.
- Fallback if the full layout runs long: single EC2 running Docker Compose (Plan 1's `docker-compose.yml`), then migrate to RDS/S3 afterwards. The time target (~2.5 h) is a guideline.
- Public TLS data and original code only (no Velocis code). Plan 1 behaviour is unchanged except where a task says so.

## Review Focus

Failure modes the spec implies but no obvious test covers, most likely first. Each has a pinned test in the task named.

1. Traffic that reaches the backend without the origin secret (direct to the EC2 IP, or via someone else's CloudFront distribution) must get 403; the health check and a correct header must still work. (Task 1; verified live in Task 7)
2. CloudFront must never cache or strip `/api/*`: caching disabled, `Authorization` forwarded, and an API 404/401/403 must reach the browser unchanged. A SPA fallback must not be implemented as distribution-wide error pages (that would turn API errors into `index.html`); deep links like `/some/page` must still return the SPA. (Task 3, Task 5)
3. SES failures (sandbox rejects an unverified recipient, throttling, no region/credentials) must become `AlertSendException`, record nothing in `alerts_sent`, and not break the batch. (Task 2)
4. A bad release (container exits or `/actuator/health` never reports UP) must roll back to the previous image and fail the deploy loudly instead of leaving the site down. (Task 4)
5. Missing or too-short secrets under the `aws` profile must stop the app at startup with a clear error, never fall back to a default; no secret value may appear in script output. (Task 2, Task 5)

---

## File Structure

```
backend/
  pom.xml                                   # + AWS SDK bom + sesv2
  src/main/java/dev/certwatcher/
    alert/SesAlertSender.java               # SES API sender, @Profile("aws")
    alert/AlertSender impl SmtpAlertSender  # becomes @Profile("!aws")
    common/AwsConfig.java                   # SesV2Client bean, @Profile("aws")
    common/OriginVerifyFilter.java          # 403 unless X-Origin-Verify matches
  src/main/resources/application-aws.yml
deploy/
  run-backend.sh                            # runs on EC2: pull params, start container, health-gate, rollback
  test/run-backend.test.sh                  # stubbed-command test
infra/
  config.env.example  README.md
  lib.sh                                    # DRY_RUN wrapper `run`, logging, secret-safe helpers
  00-preflight.sh 01-budget.sh 02-secrets.sh 03-network-db.sh 04-ecr-iam-ec2.sh
  05-s3-cloudfront.sh 06-ses.sh 07-github-oidc.sh 99-teardown.sh
  cloudfront/spa-rewrite.js  cloudfront/spa-rewrite.test.js
.github/workflows/ci.yml                    # + workflow_call trigger
.github/workflows/deploy.yml
```

---

### Task 1: Origin verification filter

**Files:**
- Create: `backend/src/main/java/dev/certwatcher/common/OriginVerifyFilter.java`
- Test: `backend/src/test/java/dev/certwatcher/common/OriginVerifyFilterTest.java`

**Interfaces:**
- Consumes: property `app.origin-verify.secret` (blank/absent = filter disabled, as in local and tests).
- Produces: a servlet `OncePerRequestFilter` bean `OriginVerifyFilter`; when enabled, any request except `/actuator/health` and `/actuator/health/**` whose `X-Origin-Verify` header is missing or not equal (constant-time compare) to the secret gets `403` with an RFC 7807 JSON body (`application/problem+json`, `detail` "Forbidden").

- [ ] **Step 1: Write failing tests** (`@SpringBootTest @AutoConfigureMockMvc`, extends `PostgresIntegrationTest`, `@TestPropertySource(properties = "app.origin-verify.secret=s3cret-origin-value-123")`): `GET /api/domains` with no header → 403; with `X-Origin-Verify: wrong` → 403; with the right header but no JWT → 401 (the filter passed it through to security); `POST /api/auth/login` with the right header and valid admin credentials → 200; `GET /actuator/health` with no header → 200; 403 body has content type `application/problem+json`. A second test class without the property: `GET /api/domains` with no header and no JWT → 401 (filter disabled; Plan 1 behaviour).
- [ ] **Step 2: Run** `cd backend && ./mvnw -q -Dtest=OriginVerifyFilterTest test`. Expected: FAIL (missing headers are not rejected).
- [ ] **Step 3: Implement** `OriginVerifyFilter` as a `@Component` with `@Order(Ordered.HIGHEST_PRECEDENCE)`, reading the secret through `@Value("${app.origin-verify.secret:}")`; compare with `MessageDigest.isEqual` on UTF-8 bytes; write the problem body directly to the response.
- [ ] **Step 4: Run** the new tests, then the whole backend suite `./mvnw -q verify`. Expected: PASS, existing 86 tests still pass.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: reject API requests lacking the CloudFront origin secret"`

---

### Task 2: SES alert sender and the `aws` profile

**Files:**
- Modify: `backend/pom.xml` (import `software.amazon.awssdk:bom`, pin the latest 2.x exact version; add `software.amazon.awssdk:sesv2`), `backend/src/main/java/dev/certwatcher/alert/SmtpAlertSender.java` (`@Profile("!aws")`)
- Create: `alert/SesAlertSender.java`, `common/AwsConfig.java`, `backend/src/main/resources/application-aws.yml`
- Test: `alert/SesAlertSenderTest.java`, `alert/AwsProfileWiringTest.java`, `auth/SecurityConfigSecretTest.java`

**Interfaces:**
- Consumes: `AlertSender`, `AlertMessage`, `AlertSendException` (Plan 1).
- Produces: `SesAlertSender(SesV2Client client, @Value("${app.alert.from}") String from)` implementing `AlertSender`; `AwsConfig` bean `SesV2Client sesV2Client()` built with `SesV2Client.create()` (default credential chain, region from `AWS_REGION`); `application-aws.yml` with **no** default secrets: datasource from `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`, `app.alert.from: ${APP_ALERT_FROM}`, `management.endpoints` unchanged, `spring.mail` omitted.

- [ ] **Step 1: Write failing tests.** `SesAlertSenderTest` (Mockito `SesV2Client`): `send` builds one `SendEmailRequest` whose destination is `admin@example.com`, source is the configured `from`, subject contains the hostname and the days remaining, body text contains the `notAfter`; a thrown `SesV2Exception` (e.g. "Email address is not verified"), `SdkClientException` (no region/credentials) and `TooManyRequestsException` each become `AlertSendException` with the original as cause. `AwsProfileWiringTest` (`@SpringBootTest`, profiles `test,aws`, `@MockitoBean SesV2Client`): the `AlertSender` bean `instanceof SesAlertSender`; with profile `test` only it is a `SmtpAlertSender`. `SecurityConfigSecretTest` (plain unit): `new SecurityConfig().jwtKey("too-short")` throws `IllegalStateException` mentioning "32 bytes"; a 32-byte value succeeds. Also assert `application-aws.yml` (read from the classpath) contains none of the strings `local-dev`, `change-me`, `password:`.
- [ ] **Step 2: Run** `./mvnw -q -Dtest='SesAlertSenderTest,AwsProfileWiringTest,SecurityConfigSecretTest' test`. Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** `SesAlertSender` (`@Component @Profile("aws")`, same subject/body wording as `SmtpAlertSender`; catch `SdkException` → `AlertSendException`), `AwsConfig`, the `@Profile("!aws")` change and `application-aws.yml`. Failure-injection behaviour is exactly what the tests above pin.
- [ ] **Step 4: Run** the new tests then `./mvnw -q verify`. Expected: PASS for all (existing 86 + Task 1's + new).
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: SES alert sender and aws profile"`

---

### Task 3: SPA routing at the edge (CloudFront Function)

**Files:**
- Create: `infra/cloudfront/spa-rewrite.js`
- Test: `infra/cloudfront/spa-rewrite.test.js` (run with `node --test infra/cloudfront`)

**Interfaces:**
- Produces: a CloudFront Function (runtime `cloudfront-js-2.0`) `handler(event)` attached to the **default (S3) behavior only**: if the request URI has no file extension (last path segment contains no `.`) it rewrites `event.request.uri` to `/index.html`; otherwise it returns the request unchanged. Task 5 attaches it to the viewer-request event of the default behavior and to no other.

- [ ] **Step 1: Write failing tests** (`node:test`, `node:assert`, load the file with `vm`/`require` and call `handler({request:{uri}})`): `/` → `/index.html`; `/login` → `/index.html`; `/some/deep/link` → `/index.html`; `/assets/index-abc123.js` → unchanged; `/favicon.svg` → unchanged; `/index.html` → unchanged.
- [ ] **Step 2: Run** `node --test infra/cloudfront`. Expected: FAIL (file missing).
- [ ] **Step 3: Implement** `handler` as a pure function (no external calls, ES5-compatible style as CloudFront expects).
- [ ] **Step 4: Run** `node --test infra/cloudfront`. Expected: 6 tests PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: CloudFront SPA rewrite function"`

---

### Task 4: On-instance deploy script with health gate and rollback

**Files:**
- Create: `deploy/run-backend.sh`, `deploy/test/run-backend.test.sh`

**Interfaces:**
- Consumes: SSM parameters under `/certwatcher/` (see Global Constraints), env `ECR_REPO_URI`, `AWS_REGION`.
- Produces: `deploy/run-backend.sh <image-tag>` (runs as root on EC2, copied to `/opt/certwatcher/run-backend.sh` by Task 5): reads parameters with `aws ssm get-parameters-by-path --with-decryption` (values go straight into `docker run -e`, never printed), logs in to ECR, pulls `<ECR_REPO_URI>:<tag>`, records the currently running tag as `/certwatcher/image-tag-previous`, replaces the container `certwatcher` (`--restart unless-stopped -p 80:8080`, env `SPRING_PROFILES_ACTIVE=aws`, `DB_URL=jdbc:postgresql://<db-host>:5432/certwatcher?sslmode=require`, `DB_USERNAME=certwatcher`, `DB_PASSWORD`, `APP_JWT_SECRET`, `APP_ADMIN_EMAIL`, `APP_ADMIN_PASSWORD`, `APP_ORIGIN_VERIFY_SECRET`, `APP_ALERT_FROM`, `AWS_REGION`, `JAVA_TOOL_OPTIONS=-Xmx512m`), then polls `http://localhost/actuator/health` for UP up to 120 s. On success it writes `/certwatcher/image-tag=<tag>`; on failure it restarts the previous tag, writes nothing, and exits non-zero.

- [ ] **Step 1: Write the failing test** `deploy/test/run-backend.test.sh`: builds a temp `PATH` of stub executables (`aws`, `docker`, `curl`, `sleep`) that append their argv to a log file; scenarios — (a) healthy: `curl` stub returns `{"status":"UP"}` → script exits 0, log shows `docker run` with the new tag and an `ssm put-parameter` of `image-tag`; (b) unhealthy: `curl` stub fails → exit non-zero, log shows `docker run` for the **previous** tag after the new one, and no `put-parameter` of `image-tag`; (c) secrets never appear on stdout/stderr (stub `aws` returns the value `SUPERSECRET`; assert the script's output does not contain it); (d) missing tag argument → usage message, exit 2.
- [ ] **Step 2: Run** `bash deploy/test/run-backend.test.sh`. Expected: FAIL (script missing).
- [ ] **Step 3: Implement** `deploy/run-backend.sh` (`set -euo pipefail`, no `set -x`, `sleep`/`curl` only through `PATH` so the stubs apply).
- [ ] **Step 4: Run** the test, plus `bash -n deploy/run-backend.sh` and `shellcheck deploy/*.sh` if installed (`brew install shellcheck`). Expected: all scenarios PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: on-instance deploy script with health gate and rollback"`

---

### Task 5: Infrastructure scripts

**Files:**
- Create: `infra/config.env.example`, `infra/lib.sh`, `infra/00-preflight.sh` … `infra/07-github-oidc.sh` (run in numeric order), `infra/99-teardown.sh`, `infra/test/dry-run.test.sh`

**Interfaces:**
- Consumes: Task 3's `spa-rewrite.js`, Task 4's `deploy/run-backend.sh`.
- Produces: `lib.sh` exposes `run <cmd…>` (prints the command; executes it only when `DRY_RUN` is unset) and `log`. Each numbered script is re-runnable (checks if the resource exists first), takes its settings from `infra/config.env` (copied from the example: `AWS_REGION`, `ADMIN_EMAIL`, `GITHUB_REPO=abhishekharis/certificate-watcher`, `BUDGET_EMAIL`, `INSTANCE_TYPE`), and writes resource ids to `infra/.state.env` (git-ignored). Contents:
  - `00-preflight`: `aws --version`, `aws sts get-caller-identity` (prints account/ARN), shows the chosen region and instance type, reminds to check Billing → Free Tier.
  - `01-budget`: monthly cost budget **$5** with an email notification at 80% actual and 100% forecast to `BUDGET_EMAIL`.
  - `02-secrets`: generates `jwt-secret` (≥ 32 random bytes), `db-password`, `admin-password`, `origin-verify` with `openssl rand`, stores them as SecureStrings, stores the String params; prints only the parameter **names**, and prints the generated admin password once to the terminal (not to a file).
  - `03-network-db`: security groups `certwatcher-ec2` (port 80 from the CloudFront prefix list only) and `certwatcher-rds` (5432 from `certwatcher-ec2` only); RDS `certwatcher-db` PostgreSQL 16, `db.t4g.micro`, 20 GB gp3, single-AZ, `--no-publicly-accessible`, master user `certwatcher`, password read from the SSM parameter created by `02-secrets` (the script refuses to run if it is missing).
  - `04-ecr-iam-ec2`: ECR repository `certwatcher-backend` (scan on push); IAM role + instance profile `certwatcher-ec2` with the least-privilege policy from Global Constraints; Elastic IP; EC2 instance (AL2023, `INSTANCE_TYPE`, role, SG, `user-data` that installs Docker and the SSM agent is already present, and creates `/opt/certwatcher`; **no secrets in user-data**); copies `deploy/run-backend.sh` via SSM.
  - `05-s3-cloudfront`: private bucket `certwatcher-frontend-<account-id>` (Block Public Access on); OAC; CloudFront Function from `spa-rewrite.js`; distribution with origin 1 = bucket (default behavior, cache policy looked up **by name** `Managed-CachingOptimized`, viewer-request function attached) and origin 2 = the Elastic IP's DNS name on HTTP 80 with custom header `X-Origin-Verify` (value from SSM, passed without echoing); ordered behaviors `/api/*` and `/actuator/health` → origin 2 with cache policy `Managed-CachingDisabled`, origin request policy `Managed-AllViewerExceptHostHeader`, all methods allowed, **no function attached**; **no custom error responses**; bucket policy allowing only this distribution; viewer protocol redirect-to-https.
  - `06-ses`: `aws sesv2 create-email-identity` for `ADMIN_EMAIL`; tells the user to click the verification email.
  - `07-github-oidc`: OIDC provider `token.actions.githubusercontent.com` (if absent) and role `certwatcher-github-deploy` whose trust policy requires `sub = repo:<GITHUB_REPO>:ref:refs/heads/main`; permissions: ECR push to the one repo, `ssm:SendCommand` on the instance + `ssm:GetCommandInvocation`, `s3:PutObject/DeleteObject/ListBucket` on the one bucket, `cloudfront:CreateInvalidation` on the one distribution. Prints the `gh variable set` commands for `AWS_ROLE_ARN`, `AWS_REGION`, `ECR_REPO_URI`, `EC2_INSTANCE_ID`, `S3_BUCKET`, `CF_DISTRIBUTION_ID`, `CF_DOMAIN`.
  - `99-teardown`: deletes everything above in reverse order, each deletion behind a typed confirmation of the resource name.

- [ ] **Step 1: Write the failing test** `infra/test/dry-run.test.sh`: copies `config.env.example` to a temp config, runs every numbered script with `DRY_RUN=1` and a stub `aws` on `PATH` that records calls and returns canned JSON; asserts (a) the stub `aws` log contains **no** mutating verb (`create-`, `put-`, `run-instances`, `delete-`, `authorize-`) executed outside `run` — i.e. in `DRY_RUN=1` mode the log is empty except read-only `describe-/get-/list-` calls; (b) the printed commands include `--no-publicly-accessible`, `com.amazonaws.global.cloudfront.origin-facing`, `Managed-CachingDisabled`, `Managed-AllViewerExceptHostHeader`, the `repo:abhishekharis/certificate-watcher:ref:refs/heads/main` trust condition, and the budget amount `5`; (c) the printed output contains no `--custom-headers`/password value for `origin-verify` or `db-password`; (d) `grep -R "CustomErrorResponses" infra` finds nothing.
- [ ] **Step 2: Run** `bash infra/test/dry-run.test.sh`. Expected: FAIL (scripts missing).
- [ ] **Step 3: Implement** `lib.sh` and the scripts per the contents above, using only AWS CLI v2 calls (no Terraform). Secret-bearing commands pass values via stdin or files in a `mktemp` directory removed on exit.
- [ ] **Step 4: Run** `bash infra/test/dry-run.test.sh`, `for f in infra/*.sh; do bash -n "$f"; done`, and `shellcheck infra/*.sh` if installed. Expected: PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: AWS infrastructure scripts with dry-run mode"`

---

### Task 6: Continuous deployment workflow

**Files:**
- Create: `.github/workflows/deploy.yml`
- Modify: `.github/workflows/ci.yml` (add `workflow_call:` trigger; restrict `push:` to `branches: [main]` so a pull request no longer runs twice)

**Interfaces:**
- Consumes: repository variables from Task 5 (`AWS_ROLE_ARN`, `AWS_REGION`, `ECR_REPO_URI`, `EC2_INSTANCE_ID`, `S3_BUCKET`, `CF_DISTRIBUTION_ID`, `CF_DOMAIN`), `deploy/run-backend.sh` already on the instance.
- Produces: workflow `Deploy` on `push` to `main`: job `ci` (`uses: ./.github/workflows/ci.yml`), then job `deploy` (`needs: ci`, `permissions: id-token: write, contents: read`, `concurrency: deploy`, environment `production`) with steps: configure AWS credentials via OIDC (`role-to-assume: ${{ vars.AWS_ROLE_ARN }}`), ECR login, `docker build` + push `backend` image as `${ECR_REPO_URI}:${GITHUB_SHA}`, `aws ssm send-command` (`AWS-RunShellScript`, `/opt/certwatcher/run-backend.sh ${GITHUB_SHA}`) then `aws ssm wait command-executed` and fail with the command's output if status ≠ Success, frontend `npm ci && npm run build`, `aws s3 sync frontend/dist s3://$S3_BUCKET --delete`, `aws cloudfront create-invalidation --paths '/*'`, then smoke checks: `curl -fsS https://$CF_DOMAIN/actuator/health` contains `UP` and `curl -fsS https://$CF_DOMAIN/` contains `Certificate Watcher`.

- [ ] **Step 1: Write the workflow files** per the contract above; no secrets in the file, only `vars.*`.
- [ ] **Step 2: Validate** with `actionlint` if installed (`brew install actionlint`), otherwise `python3 -c "import yaml,sys;[yaml.safe_load(open(f)) for f in sys.argv[1:]]" .github/workflows/*.yml`; also assert with `grep` that `deploy.yml` contains `id-token: write` and does not contain `AWS_ACCESS_KEY_ID`. Expected: no errors.
- [ ] **Step 3: Confirm CI still runs** by opening a pull request from the branch and checking the `CI` run (`gh run list`); the deploy workflow must not run for it. Expected: CI green exactly once for the PR, Deploy not triggered.
- [ ] **Step 4: Commit** `git add -A && git commit -m "ci: continuous deployment to AWS via OIDC and SSM"`

---

### Task 7: Runbook, first manual deployment, enable automation

**Files:**
- Create: `infra/README.md`
- Modify: `README.md` (add a "Deploying to AWS" section and the live URL)

**Interfaces:**
- Consumes: everything above. Produces: a working deployment at `https://<distribution>.cloudfront.net` and a documented runbook.

This task is **human-gated**: stop and ask for approval before every non-dry-run script, and stop if any prerequisite below is missing.

- [ ] **Step 1: Prerequisites (user).** Install and configure the AWS CLI v2 (`brew install awscli`; `aws configure sso` or access keys for an IAM user with the permissions to create the resources), check Billing → Free Tier, copy `infra/config.env.example` to `infra/config.env` and fill it in. Expected: `aws sts get-caller-identity` shows the intended account.
- [ ] **Step 2: Budget first.** `DRY_RUN=1 infra/00-preflight.sh && DRY_RUN=1 infra/01-budget.sh`, show the output, get approval, run both for real. Expected: budget `certwatcher-monthly` exists (`aws budgets describe-budgets`), and the user confirms the confirmation email.
- [ ] **Step 3: Create the stack in numeric order** `02 → 03 → 04 → 05 → 06 → 07` (each script: dry-run, show, approval, real run). Click the SES verification email. Expected after each script: it prints the resource ids it saved to `infra/.state.env`.
- [ ] **Step 4: Verify the security properties** (record each command and its output in `infra/README.md` under "Verification"):
  - `aws rds describe-db-instances` → `PubliclyAccessible: false`.
  - `aws ec2 describe-security-groups` → `certwatcher-ec2` ingress is only the CloudFront prefix list; `certwatcher-rds` ingress is only `certwatcher-ec2`.
  - `curl -m 5 http://<elastic-ip>/api/domains` times out (SG), and a request through CloudFront without a JWT returns 401 (header injected by CloudFront).
  - Calling the origin with a CloudFront-side-simulated path but no `X-Origin-Verify` is covered by Task 1; here, `curl -s -o /dev/null -w '%{http_code}' https://<cf>/api/domains` → `401` (not 403, not an `index.html` 200) and `https://<cf>/api/domains/99999999` with a valid token → `404` JSON (not HTML).
  - `curl -s https://<cf>/some/deep/link | grep 'Certificate Watcher'` → match (SPA fallback works).
  - `aws cloudfront get-distribution-config` → `/api/*` behavior has CachingDisabled and the all-viewer-except-host policy; no `CustomErrorResponses`.
  - `aws ssm get-parameter --name /certwatcher/jwt-secret` without `--with-decryption` shows ciphertext, and `grep -R` of the repo for the generated secrets finds nothing.
- [ ] **Step 5: First deploy by hand.** Build and push the image from your machine once (`docker build`, `aws ecr get-login-password | docker login`, `docker push`), then `aws ssm send-command` the run script with that tag, upload the frontend (`npm run build`, `aws s3 sync`, invalidate). Expected: `https://<cf>/actuator/health` → `UP`; sign in with `admin@example.com` and the generated admin password; add `example.com`; within seconds the dashboard shows a real status.
- [ ] **Step 6: Email end to end.** Via SSM Run Command on the instance, send one test message with `aws sesv2 send-email` from the verified address to itself (this proves the instance role, the sandbox identity and the region together). If a monitored domain's certificate is within 30 days, also confirm the real alert arrives. Expected: the test email arrives; no SMTP credentials exist anywhere.
- [ ] **Step 7: Enable CD.** Run the `gh variable set …` commands printed by `07-github-oidc`, then merge to `main` (with the user's approval) and watch the `Deploy` run. Expected: both jobs green and the smoke checks pass. Then prove rollback live (Review Focus 4): through SSM run `/opt/certwatcher/run-backend.sh no-such-tag` and confirm the command fails, `/certwatcher/image-tag` is unchanged and `https://<cf>/actuator/health` is still `UP`.
- [ ] **Step 8: Docs and commit.** Write `infra/README.md` (prerequisites, run order, how to rotate a secret, how to roll back, the teardown checklist, expected monthly cost with the unverified-estimate caveat, the HTTP-inside-AWS limit and the custom-domain fix) and the README section; `git add -A && git commit -m "docs: AWS runbook and live URL"`.

---

## Plan 2 done when

The app is live at the CloudFront URL; the verification commands in Task 7 all pass and are recorded in `infra/README.md`; a push to `main` deploys automatically and a broken release rolls back; the billing alert exists; and the teardown checklist has been read through once by the user.
