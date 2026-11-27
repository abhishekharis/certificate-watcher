# Certificate Expiry Watcher — Plan 3: Finish and Ship (autonomous)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (a single agent, inline, in order). Steps use checkbox (`- [ ]`) syntax for tracking. The repository owner is **not available** during execution: nothing below waits for a human. Where a step truly needs one (an account sign-up, an expired login), the plan says what to do instead.

**Goal:** Take the project from "Plan 1 merged, Plan 2 half-run" to a finished product: hardened code, a proven AWS deployment with screenshots, a screen recording and a clean teardown, a ready-to-run free always-on hosting setup, and complete documentation.

**Architecture:** No new architecture. Spring Boot backend + React frontend + Postgres (Plan 1); AWS scripts, deploy script and workflows (Plan 2); this plan adds a login limiter, a few fixes, a Playwright capture tool, a complete teardown, a free single-VM Compose setup (Caddy + Postgres + backend), and docs.

**Tech Stack:** Java 25 / Spring Boot 4.1.2, React + TypeScript (Vite, Vitest), Postgres 16, Docker Compose, AWS CLI v2, Playwright (capture only), GitHub Actions, bash, Caddy.

**Spec:** `docs/superpowers/specs/2026-11-10-certificate-watcher-design.md`; also read `docs/superpowers/plans/2026-11-10-plan-2-aws-deployment.md` and `docs/hosting-alternatives.md`.

## Global Constraints

**Authorization envelope (this is the owner's standing approval; nothing outside it is allowed):**
- AWS: only account `699073937870`, only region `us-east-2` (an organization policy blocks other regions), only resources named `certwatcher*` created by `infra/`. Abort the AWS phase if `aws sts get-caller-identity` shows another account. Expected spend under $3; the whole AWS stack must be torn down within 24 hours of creation, in the same run. Never create IAM users or access keys.
- Git: may push branches, open pull requests, and **merge a pull request into `main` only when its CI is green**; never force-push `main`; never rewrite published history except rebasing the unmerged `feature/plan-2-aws`.
- Email: the Gmail connector may be used only to find the one SES verification message (sender `no-reply-aws@amazon.com`, received after the run started) and open its link. Read nothing else; never quote email contents.
- **Models: use only the current session model. Never use Fable or Opus, never pass a `model` override to an agent.**
- Secrets are never printed, logged, committed or put in command lines (use env vars, files, SSM). The deployed admin password is read from SSM into an environment variable only.
- Never paste the owner's email address, account ids or tokens into committed docs except where a task says so (the admin login email `admin@example.com` is a local-dev placeholder; deployed docs say "the admin email").
- Tests first (TDD) for all code; run the relevant suite after each task; commit after each task with the project's commit style and attribution lines.
- Every human-only step is recorded in `docs/BLOCKED.md` (what, why, the exact command or click to finish) and the plan **continues with the next task**; it never stalls.
- If any AWS resource exists and credentials expire or a step fails: run Task 2's `infra/99-teardown.sh` immediately; if that is impossible, list every leftover resource and the exact teardown command in `docs/BLOCKED.md` as **URGENT**.

**Fixed values:** repo `abhishekharis/certificate-watcher`; backend `./mvnw`; frontend Node 24; thresholds 30/14/7; local admin `admin@example.com` / `change-me-local` (becomes compose-only in Task 5); scratch npm cache: pass `--cache <scratchpad>/npm-cache` (the user's `~/.npm` has root-owned files); Docker Desktop must be running (start with `open -a Docker`); host Postgres port is 5433.

## Review Focus

1. **Teardown leaves nothing billable**: CloudFront needs disable → wait → delete; security groups only after the instance and database are gone; the Elastic IP is released; the S3 bucket is emptied. A read-only inventory must prove it. (Task 2)
2. **Credentials expire mid-run**: the agent must detect it, run teardown first if anything exists, and otherwise report exact leftovers. (Constraints; Tasks 9)
3. **Login limiter behind proxies**: one attacker must not lock the admin out from another address; spoofed `X-Forwarded-For` must not bypass it; memory must not grow without bound. (Task 4)
4. **Memory on a 1 GB free VM**: backend + Postgres + Caddy must fit; an out-of-memory kill would silently stop the 06:00 job. (Task 10)
5. **Capture robustness**: the demo script depends on live internet sites and asynchronous checks; it must wait for statuses, tolerate sites changing, and fail only when login or the dashboard is broken. (Task 8)

---

## File Structure

```
backend/src/main/java/dev/certwatcher/auth/  LoginRateLimiter, TooManyAttemptsException (+ AuthController, GlobalExceptionHandler edits)
backend/src/main/java/dev/certwatcher/check/CheckService.java      # in-flight guard
backend/src/main/java/dev/certwatcher/domain/DomainRow|DomainView  # + errorMessage
backend/src/main/resources/application-prod.yml                     # free-VM profile (SMTP, no secrets)
frontend/src/ api/types.ts, components/DomainTable.tsx              # show the UNREACHABLE reason
infra/ 99-teardown.sh (complete), inventory.sh, lib.sh, test/teardown.test.sh, test/inventory.test.sh, test/workflows.test.sh
e2e/ package.json, capture.mjs                                      # Playwright screenshots + video
deploy/free-vm/ docker-compose.prod.yml, Caddyfile, .env.example, setup-vm.sh, deploy.sh, test/prod-compose.test.sh
.github/workflows/ deploy.yml (guard), deploy-vm.yml
docs/ media/, BLOCKED.md, DEPLOY-FREE.md; README.md, infra/README.md
```

---

### Task 1: Sync the repository and establish a green baseline

**Files:** none new (git operations).

**Interfaces:** Produces: `feature/plan-2-aws` rebased onto `origin/main`, pushed, with an open pull request ("PR 2") that is **not merged yet**.

- [ ] **Step 1: Update.** `git fetch origin && git checkout main && git pull --ff-only`, then `git checkout feature/plan-2-aws && git rebase origin/main`. Plan 1's commits were squashed/merged into `main`, so expect conflicts only if files diverged; resolve in favour of the branch's newer content for `infra/`, `deploy/`, `.github/`, `docs/`, and `main`'s version of Plan 1 files. Expected: `git status` clean, `git log origin/main..HEAD` shows only Plan 2 + docs commits.
- [ ] **Step 2: Baseline tests** (start Docker first): `cd backend && ./mvnw -q verify`; `cd frontend && npx vitest run && npx tsc --noEmit`; `node --test 'infra/**/*.test.js'`; `bash deploy/test/run-backend.test.sh`; `bash infra/test/dry-run.test.sh`. Expected: all pass (backend 102 tests, frontend 12).
- [ ] **Step 3: Push and open PR 2.** `git push -u origin feature/plan-2-aws`, `gh pr create --base main` with a detailed description (use the `mattpocock-skills:pr` template). Wait for CI (`gh run watch`). Expected: green.
- [ ] **Step 4: Commit** nothing (no file changes); record the baseline test counts in the ledger.

---

### Task 2: Complete the teardown script and add a leftover inventory

**Files:**
- Modify: `infra/99-teardown.sh`, `infra/lib.sh` (`confirm_name` honours `ASSUME_YES=1`)
- Create: `infra/inventory.sh`, `infra/test/teardown.test.sh`, `infra/test/inventory.test.sh`

**Interfaces:**
- Produces: `infra/99-teardown.sh` that really deletes everything in dependency order: IAM deploy role → CloudFront distribution (`update-distribution` with `Enabled=false`, `wait distribution-deployed`, `delete-distribution`) → function → OAC → S3 bucket (emptied) → EC2 instance (`wait instance-terminated`) → Elastic IP → instance profile and role → ECR repository → RDS (`delete-db-instance --skip-final-snapshot --delete-automated-backups`, wait) → security groups (RDS then EC2) → SSM parameters → SES identity. It reads ids from `infra/.state.env` and works when some are missing. `inventory.sh` is read-only and exits **1** if any of these exist: EC2 instance named `certwatcher`, Elastic IP, RDS `certwatcher-db`, security groups `certwatcher-*`, S3 `certwatcher-frontend-*`, CloudFront distribution with comment "Certificate Watcher", ECR `certwatcher-backend`; exits 0 otherwise, printing one line per category.

- [ ] **Step 1: Write failing tests.** `teardown.test.sh` (stub `aws`, `DRY_RUN=1`, `ASSUME_YES=1`, a state file with every id set): the printed commands contain `update-distribution`, `delete-distribution`, `terminate-instances`, `release-address`, `delete-db-instance`, `delete-security-group`, `delete-parameters`; line order: `delete-distribution` after `wait distribution-deployed`; `delete-db-instance` before the first `delete-security-group`; `terminate-instances` before `release-address`; with an **empty** state it still exits 0. `inventory.test.sh`: stub returns nothing → exit 0; stub reports one RDS instance → exit 1 and the output names it.
- [ ] **Step 2: Run** both with `bash`. Expected: FAIL.
- [ ] **Step 3: Implement** the changes above (CloudFront disabling: read the config with `get-distribution-config`, set `Enabled=false` in a temp JSON using `python3`, pass `--if-match` the ETag).
- [ ] **Step 4: Run** the new tests, `bash infra/test/dry-run.test.sh`, and `bash -n infra/*.sh` (also under `/bin/bash`). Expected: PASS.
- [ ] **Step 5: Commit** `git add -A && git commit -m "infra: complete teardown and add leftover inventory"`

---

### Task 3: Make the deploy workflow safe when AWS is not set up

**Files:** Modify `.github/workflows/deploy.yml`; Create `infra/test/workflows.test.sh`.

**Interfaces:** Produces: job `deploy` runs only when repository variable `AWS_ROLE_ARN` is non-empty, so pushes to `main` after teardown (or before setup) do not fail.

- [ ] **Step 1: Failing test** `workflows.test.sh`: using `ruby -ryaml`, assert `deploy.yml`'s `deploy` job has `if` containing `vars.AWS_ROLE_ARN`, that `ci` has no such `if`, and that no workflow contains `AWS_ACCESS_KEY_ID`.
- [ ] **Step 2: Run** `bash infra/test/workflows.test.sh`. Expected: FAIL.
- [ ] **Step 3: Implement** `if: ${{ vars.AWS_ROLE_ARN != '' }}` on the `deploy` job.
- [ ] **Step 4: Run** the test. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -am "ci: skip AWS deploy when AWS variables are not set"` (add the test file).

---

### Task 4: Login attempt limiter

**Files:**
- Create: `backend/src/main/java/dev/certwatcher/auth/LoginRateLimiter.java`, `TooManyAttemptsException.java`
- Modify: `AuthController.java`, `common/GlobalExceptionHandler.java`, `application-aws.yml` and the new `application-prod.yml` (Task 10) with `server.forward-headers-strategy: framework`
- Test: `auth/LoginRateLimiterTest.java`, `auth/AuthRateLimitTest.java`

**Interfaces:**
- Produces: `@Component LoginRateLimiter(Clock clock, @Value("${app.auth.max-failures:5}") int maxFailures, @Value("${app.auth.window:PT15M}") Duration window)` with `boolean isBlocked(String clientKey)`, `void recordFailure(String clientKey)`, `void recordSuccess(String clientKey)`; `TooManyAttemptsException(Duration retryAfter)`; the handler returns `429` as RFC 7807 with a `Retry-After` header. The client key is `request.getRemoteAddr()` (the framework resolves `X-Forwarded-For` only under profiles that enable forward headers).

- [ ] **Step 1: Failing tests.** `LoginRateLimiterTest` (fixed, advanceable clock): 4 failures → not blocked; 5th → blocked; after the window passes → not blocked; `recordSuccess` clears the count; two keys are independent; after many distinct keys expire, the internal map shrinks (assert via a package-private `size()`). `AuthRateLimitTest` (`@SpringBootTest @AutoConfigureMockMvc`, extends `PostgresIntegrationTest`): 5 wrong-password logins from `127.0.0.1` → 401 each; the 6th (even with the correct password) → 429 with `Retry-After`; a login from `10.0.0.9` still → 200; a successful login before the limit resets the count; an `X-Forwarded-For: 1.2.3.4` header does not change which client is counted (forwarded headers are ignored under the test profile).
- [ ] **Step 2: Run** `cd backend && ./mvnw -q -Dtest='LoginRateLimiterTest,AuthRateLimitTest' test`. Expected: FAIL.
- [ ] **Step 3: Implement** with a `ConcurrentHashMap<String, Deque<Instant>>` (or counter + first-failure time), pruning expired entries on each call. Existing auth tests share one client address, so give the other test classes' logins `app.auth.max-failures` headroom via the test profile (`app.auth.max-failures: 1000` in `application-test.yml`; `AuthRateLimitTest` overrides it to 5 with `@TestPropertySource`).
- [ ] **Step 4: Run** the new tests, then `./mvnw -q verify`. Expected: PASS, no regressions.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: limit failed login attempts per client address"`

---

### Task 5: Remove known dev secrets from the application jar

**Files:** Delete `backend/src/main/resources/application-local.yml`; Modify `docker-compose.yml`, `README.md`; Test `backend/src/test/java/dev/certwatcher/auth/NoDevSecretsInJarTest.java`.

**Interfaces:** Produces: the dev credentials exist only in `docker-compose.yml` (`APP_ADMIN_EMAIL`, `APP_ADMIN_PASSWORD`, `APP_JWT_SECRET` env of the backend service) and in the README's dev-mode command; the packaged jar has no working default secrets.

- [ ] **Step 1: Failing test:** `new ClassPathResource("application-local.yml").exists()` is `false`, and no file under `target/classes` contains `change-me-local` or `local-dev-secret`.
- [ ] **Step 2: Run** it. Expected: FAIL.
- [ ] **Step 3: Implement** the move; drop `SPRING_PROFILES_ACTIVE: local` from compose; README dev-mode becomes `APP_ADMIN_EMAIL=… APP_ADMIN_PASSWORD=… APP_JWT_SECRET=… ./mvnw spring-boot:run`.
- [ ] **Step 4: Verify** `./mvnw -q verify`, then `docker compose up --build -d`, wait for `localhost:8080/actuator/health` UP, and a login with `admin@example.com` / `change-me-local` returns 200. Expected: all pass.
- [ ] **Step 5: Commit** `git add -A && git commit -m "fix: keep development credentials out of the packaged jar"`

---

### Task 6: One check at a time per domain

**Files:** Modify `check/CheckService.java`; Test `check/CheckServiceTest.java` (add a test).

**Interfaces:** `CheckService.check(long domainId): Optional<CheckResult>` additionally returns `Optional.empty()` immediately when a check of that domain is already running (a `ConcurrentHashMap.newKeySet()` of ids, removed in `finally`).

- [ ] **Step 1: Failing test** `twoOverlappingChecksOfOneDomainCallTheFetcherOnceAndSendOneAlert`: a fetcher answer that blocks on a `CountDownLatch`; start two `check(id)` calls on two threads; release; assert the fetcher was invoked once and exactly one `CheckResult` row exists for the domain; a later sequential check still runs.
- [ ] **Step 2: Run** `./mvnw -q -Dtest=CheckServiceTest test`. Expected: FAIL.
- [ ] **Step 3: Implement** the guard (add before the fetch; always release in `finally`).
- [ ] **Step 4: Run** the test and the full suite. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -am "fix: never run two checks of the same domain at once"`

---

### Task 7: Show why a domain is unreachable

**Files:** Modify `domain/DomainRow.java`, `domain/DomainView.java`, `domain/DomainRepository.java` (projection adds `r.errorMessage`), `domain/DashboardService.java`, `frontend/src/api/types.ts`, `frontend/src/components/DomainTable.tsx` and their tests.

**Interfaces:** `DomainRow`/`DomainView` gain a trailing `String errorMessage` (null unless the latest result is `UNREACHABLE`); frontend `DomainView.errorMessage: string | null`; the table shows the message as a second line under the badge for UNREACHABLE rows.

- [ ] **Step 1: Failing tests.** Backend `DashboardQueryTest`: an UNREACHABLE result with message `"boom"` → `view.errorMessage()` is `"boom"`; an OK result → `null`. Frontend `DomainTable.test.tsx`: an UNREACHABLE row with `errorMessage: 'Connection refused'` renders that text; other rows render none.
- [ ] **Step 2: Run** both. Expected: FAIL.
- [ ] **Step 3: Implement** (keep the JPQL a single statement; the statement-count test must still pass).
- [ ] **Step 4: Run** `./mvnw -q verify` and `cd frontend && npx vitest run && npx tsc --noEmit && npm run build`. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -am "feat: show the reason a domain is unreachable"`

---

### Task 8: Screenshot and screen-recording tool

**Files:** Create `e2e/package.json` (`"type": "module"`, dev dependency `playwright`), `e2e/capture.mjs`, `docs/media/.gitkeep`.

**Interfaces:** `node e2e/capture.mjs --base <url> --out <dir>` with env `E2E_EMAIL`, `E2E_PASSWORD`. It logs in, adds `github.com`, `spring.io`, `apple.com`, `expired.badssl.com`, `httpforever.com`, waits (max 90 s) until no row shows "Checking…", then writes into `<dir>`: `01-login.png`, `02-dashboard.png`, `03-rejected-input.png` (after trying `localhost`, which the app must refuse with a visible error), `demo.webm` (Playwright video, ≤ 60 s, 1280×800). Exit 0 if login works, the dashboard has ≥ 3 rows and the rejection message shows; sites that changed status are only logged. If `ffmpeg` exists also writes `demo.gif`. It deletes the domains it added.

- [ ] **Step 1: Failing check.** Start the local stack (`docker compose up --build -d`). Run `E2E_EMAIL=admin@example.com E2E_PASSWORD=change-me-local node e2e/capture.mjs --base http://localhost:3000 --out docs/media/local`. Expected: FAIL (script missing).
- [ ] **Step 2: Install** `cd e2e && npm install --cache <scratchpad>/npm-cache && PLAYWRIGHT_BROWSERS_PATH=<scratchpad>/pw npx playwright install chromium` (use that same browsers path for every run).
- [ ] **Step 3: Implement** `capture.mjs` (use accessible selectors: labels "Email", "Password", "Hostname", button names "Sign in", "Add domain"; wait on the absence of text "Checking…"; never print the password).
- [ ] **Step 4: Run** the command again. Expected: exit 0; the four files exist and each PNG is > 10 KB; open `02-dashboard.png` and confirm it shows ≥ 3 distinct statuses (read the image).
- [ ] **Step 5: Commit** the tool and the local media (`git add e2e docs/media && git commit -m "feat: screenshot and recording tool with local evidence"`). Keep `demo.webm` under 10 MB.

---

### Task 9: The one-day AWS demonstration (autonomous, inside the authorization envelope)

**Files:** Create `docs/media/aws/*`; Modify `infra/README.md` (Verification section), `docs/BLOCKED.md`.

**Interfaces:** Consumes Tasks 1–8 (merged work is not required for the manual deployment; Step 8 merges PR 2). Produces: evidence of a working AWS deployment, then a verified empty account.

- [ ] **Step 1: Preflight.** `aws sts get-caller-identity` must succeed with account `699073937870` and `AWS_REGION=us-east-2` in `infra/config.env`; `bash infra/inventory.sh` must exit 0 (nothing left over). If credentials are expired or invalid: write `docs/BLOCKED.md` item "AWS login expired: run `aws login`, then re-run Task 9 only", **skip to Task 10**.
- [ ] **Step 2: Create the stack.** For each of `03-network-db`, `04-ecr-iam-ec2`, `06-ses`, `05-s3-cloudfront` in this order: run with `DRY_RUN=1`, check that the printed commands match the envelope (account, region, `certwatcher` names only, `--no-publicly-accessible`, CloudFront prefix list, no `CustomErrorResponses`), then run for real. From here on, any failure → run Step 8's teardown immediately (Step 9 rule). Skip `07-github-oidc` until Step 7. (`01-budget` is already satisfied by the existing budget; `02-secrets` already ran.)
- [ ] **Step 3: SES verification.** Use the Gmail connector to find the newest message from `no-reply-aws@amazon.com` received after Step 2 started, extract the verification link, open it with `curl -sL`, and confirm `aws sesv2 get-email-identity` shows `VerifiedForSendingStatus: true`. If the connector is unavailable: `docs/BLOCKED.md` item "click the SES verification link", continue (email-dependent checks are skipped).
- [ ] **Step 4: First deploy by hand.** `docker build` the backend, ECR login, push `:manual-1`; `aws ssm send-command` the installed script `/opt/certwatcher/run-backend.sh manual-1` and poll `get-command-invocation` until `Success`; build the frontend and `aws s3 sync … --delete`; `aws cloudfront create-invalidation`. Expected: `https://<cloudfront-domain>/actuator/health` → `UP` (retry up to 10 minutes while the distribution deploys).
- [ ] **Step 5: Verify the security properties** and save the commands and outputs in `infra/README.md` → "Verification": RDS `PubliclyAccessible=false`; EC2 security group ingress is only the CloudFront prefix list; RDS group only from the EC2 group; `curl -m 5 http://<elastic-ip>/api/domains` times out; `curl -s -o /dev/null -w '%{http_code}' https://<cf>/api/domains` → `401`; an authenticated `DELETE` of a missing id returns JSON `404` (not HTML); `https://<cf>/some/deep/link` returns the app (HTML containing "Certificate Watcher"); the distribution config has Managed-CachingDisabled for `/api/*` and no `CustomErrorResponses`; the secret parameters read without decryption show ciphertext. Any failed check is a stop: fix the cause if it is a script bug, otherwise teardown.
- [ ] **Step 6: Evidence.** Read the admin password into `E2E_PASSWORD` from SSM without printing it, then `node e2e/capture.mjs --base https://<cf> --out docs/media/aws`. If SES is verified, send one test mail from the instance through SSM using `aws sesv2 send-email` to the admin address and record only the returned `MessageId`. Prove rollback: run `/opt/certwatcher/run-backend.sh no-such-tag` through SSM, confirm the command fails and `/actuator/health` is still `UP`.
- [ ] **Step 7: Prove continuous deployment once.** First `git push` every commit from Tasks 2–8 and wait for green CI on PR 2 so the merge carries them. Then run `07-github-oidc.sh` (dry run first), set the printed repository variables with `gh variable set`, merge PR 2 into `main` (CI must be green), watch the `Deploy` run until green (`gh run watch`), then fetch `https://<cf>/` again. Expected: the workflow succeeded and the site still works. Record the run URL.
- [ ] **Step 8: Tear down the same run.** `ASSUME_YES=1 bash infra/99-teardown.sh`, then `gh variable delete` each variable set in Step 7, then `bash infra/inventory.sh`. Expected: inventory exits 0. If the inventory finds anything, re-run teardown steps for it; if still non-empty write **URGENT** in `docs/BLOCKED.md` with each leftover and its delete command.
- [ ] **Step 9: Cleanup-on-failure rule.** If any earlier step failed after resources existed, do Step 8 first, then record the failure and cause in `docs/BLOCKED.md`; do not retry the demonstration in this run.
- [ ] **Step 10: Commit** `git add -A && git commit -m "docs: AWS demonstration evidence and verification"` (media only if each file is < 10 MB).

---

### Task 10: Free always-on hosting on a single VM

**Files:**
- Create: `backend/src/main/resources/application-prod.yml`, `backend/src/test/java/dev/certwatcher/alert/ProdProfileWiringTest.java`, `deploy/free-vm/docker-compose.prod.yml`, `Caddyfile`, `.env.example`, `setup-vm.sh`, `deploy.sh`, `test/prod-compose.test.sh`, `.github/workflows/deploy-vm.yml`, `docs/DEPLOY-FREE.md`

**Interfaces:**
- `application-prod.yml`: datasource from `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`; `spring.mail.host|port|username|password` from `MAIL_HOST|MAIL_PORT|MAIL_USERNAME|MAIL_PASSWORD` with `auth` and `starttls` enabled; `app.alert.from: ${APP_ALERT_FROM}`; `server.forward-headers-strategy: framework`; no secrets or defaults (the same rule as `application-aws.yml`).
- `docker-compose.prod.yml` services `postgres` (16-alpine, small settings, `mem_limit: 160m`), `backend` (image `ghcr.io/abhishekharis/certificate-watcher-backend:${TAG}`, `mem_limit: 480m`, `JAVA_TOOL_OPTIONS=-Xmx300m -XX:+UseSerialGC`, profile `prod`), `caddy` (2-alpine, `mem_limit: 48m`, reverse-proxies `/api/*` and `/actuator/health` to the backend and serves the built frontend; automatic HTTPS for `${DOMAIN}`). `.env.example` lists every variable with placeholders only. `deploy.sh <tag>` pulls, restarts and health-gates with rollback like `deploy/run-backend.sh`. `deploy-vm.yml` runs only when repository variable `VM_HOST` is non-empty: build and push to `ghcr.io`, then SSH (`VM_SSH_KEY` secret, `VM_HOST_KEY` variable) and run `deploy.sh`.

- [ ] **Step 1: Failing tests.** `ProdProfileWiringTest`: with profile `prod` the `AlertSender` is a `SmtpAlertSender`, and `application-prod.yml` has no hard-coded secret values (reuse the placeholder rule from `SecurityConfigSecretTest`). `prod-compose.test.sh`: generate a throwaway `.env` in a temp dir (random secrets, `DOMAIN=localhost`), build the frontend into the Caddy volume, `docker compose -f … up -d --build`, wait for health, then assert: `curl -k https://localhost/actuator/health` is `UP`; a login through `https://localhost/api/auth/login` returns 200; **the sum of the three containers' memory (`docker stats --no-stream`) is under 700 MiB** after startup and one domain check; then `down -v`.
- [ ] **Step 2: Run** both. Expected: FAIL.
- [ ] **Step 3: Implement** the files above. `setup-vm.sh` (Debian/Ubuntu): 2 GB swap file, Docker install, `ufw` allowing only 22/80/443, non-root deploy user. Choose the hostname as `<dashed-ip>.sslip.io` by default (documented fallback: a DuckDNS name).
- [ ] **Step 4: Run** `./mvnw -q verify` and `bash deploy/free-vm/test/prod-compose.test.sh`. Expected: PASS; if the memory total is over budget, lower `-Xmx` or Postgres settings and rerun until it passes.
- [ ] **Step 5: Provision only if possible.** If `gcloud` is installed, authenticated and a billing-enabled project is configured (`gcloud config get-value project`, `gcloud billing projects describe`), create an `e2-micro` in `us-central1-a` (standard 30 GB disk, ports 80/443 only), run `setup-vm.sh`, deploy, verify with `e2e/capture.mjs`, and record the URL. Otherwise write `docs/DEPLOY-FREE.md` (exact click-and-command steps, expected ten minutes of human work, the unverified public-IP charge to check before launch) and add a `docs/BLOCKED.md` item "create the free VM account".
- [ ] **Step 6: Commit** `git add -A && git commit -m "feat: free always-on single-VM deployment"`

---

### Task 11: Documentation, final review, merge and report

**Files:** Modify `README.md`, `infra/README.md`; Create/Update `docs/BLOCKED.md`; update the project memory note.

- [ ] **Step 1: README.** Add: a "Live demo and evidence" section embedding `docs/media/local/02-dashboard.png` and, when present, the AWS screenshots with links to `demo.webm`; "Where it runs" (local, AWS one-day stack with teardown, free VM) with cost notes; remove the placeholder badge text; correct the test counts from real output; keep security and design sections accurate (login limiter added, dev secrets moved).
- [ ] **Step 2: Final review on the current model only.** Dispatch one fresh reviewer agent **without a `model` override** (or, if agents are unavailable, do a careful self-review), using `superpowers:requesting-code-review` with the diff from `origin/main`, this plan's Review Focus and the ledger rulings. Grade by effect, fix Critical/Important findings test-first, ledger the Minor ones.
- [ ] **Step 3: Full verification.** Backend `./mvnw -q verify`; frontend vitest + tsc + build + lint; `node --test 'infra/**/*.test.js'`; every `infra/test/*.sh`, `deploy/test/*.sh` and `deploy/free-vm/test/*.sh`; `bash infra/inventory.sh` (if AWS credentials work). Expected: all green; paste the counts into the final report.
- [ ] **Step 4: Merge.** Push, wait for green CI, merge every open PR into `main` (squash is acceptable), pull `main`, confirm CI green on `main` (`gh run list --branch main --limit 1`).
- [ ] **Step 5: Hand-off files.** Finalise `docs/BLOCKED.md` (empty sections removed; each item has the exact command or click). Update the memory note `project_certificate-watcher.md` with the new status. Stop local containers (`docker compose down`).
- [ ] **Step 6: Final report** as the last message: what shipped (with links), test counts, evidence file paths, AWS spend note (stack lifetime), the AWS inventory result, and every `docs/BLOCKED.md` item with its one-line fix.

---

## Done when

`main` contains all of the above with green CI; `docs/media/` holds real screenshots and a recording; the AWS inventory is empty (or `docs/BLOCKED.md` lists each leftover as URGENT); the free-VM deployment is either live or fully prepared with its few human-only steps written down; and the final report lists anything still blocked.
