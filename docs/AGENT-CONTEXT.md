# Certificate Expiry Watcher: Agent Context

Purpose: give a new AI agent a full working model of this codebase, how it runs, and what is and is not done.
Written from the code on branch `feature/plan-2-aws` (HEAD `6d5f07f`). Where this document and the code disagree, the code wins.
Design rationale lives in `docs/superpowers/specs/2026-11-10-certificate-watcher-design.md`; task-by-task plans in `docs/superpowers/plans/`; user-facing docs and the "design decisions" essays in `README.md`.

## 1. What the product is

A single-admin web app that monitors the TLS certificates of user-listed domains and emails the admin **30, 14 and 7 days** before expiry.
A daily job checks every domain, each result is stored, and a React dashboard shows status, days left, expiry date and issuer.
It is a portfolio project (closing Java/Spring Boot skill gaps), so design choices favour demonstrable good practice (explicit JPA mapping, N+1 avoided, SSRF guard, transaction boundaries) over feature breadth.

## 2. Status

| Area | State |
|---|---|
| Plan 1: backend, frontend, Docker Compose, CI | Built. Open as PR #1 (`feature/plan-1-application` -> `main`), **not merged**. |
| Plan 2: AWS code (origin filter, SES sender, CloudFront function, deploy script, infra scripts, CD workflow) | Written and committed on `feature/plan-2-aws`, stacked on Plan 1. Tested only with stubs/dry-run. |
| Plan 2: real AWS resources | **Nothing has been created.** AWS CLI is not installed/configured on the user's machine. |

Branch order: `main` <- `feature/plan-1-application` <- `feature/plan-2-aws`.

Not implemented (by design, see README "Known limits"): multi-user registration, check-history UI, "check now" button, refresh tokens, login rate limiting, alerts for UNREACHABLE/EXPIRED, distributed scheduler lock (single instance only).

## 3. Stack and layout

- Backend: Java 25, Spring Boot 4.1.2, Maven (`backend/`), Postgres 16, Flyway, Spring Security resource server (HS256 JWT), AWS SDK v2 `sesv2`.
- Frontend: React 19, TypeScript, Vite, TanStack Query, react-router-dom 7, Vitest + Testing Library (`frontend/`).
- Local stack: `docker-compose.yml` (postgres, mailpit, backend, frontend/nginx).
- Cloud: EC2 (Docker) + RDS + S3 + CloudFront + SES + SSM, provisioned by `infra/*.sh` (AWS CLI only, no Terraform).

```
backend/src/main/java/dev/certwatcher/
  auth/    User, UserRepository, AuthController, JwtService, SecurityConfig, AdminSeeder
  domain/  Domain, DomainController/Service, DashboardService, DomainRepository, TargetValidator (SSRF guard), DTOs, exceptions
  check/   CertificateFetcher (interface) + TlsCertificateFetcher, CheckService, CheckBatchRunner,
           DailyCheckJob, StartupCatchUp, CheckOnAddListener, StatusRule, CheckResult(+Repository)
  alert/   AlertSender (interface) + SmtpAlertSender / SesAlertSender, AlertEvaluator, AlertSent(+Repository)
  common/  ClockConfig, AsyncConfig, GlobalExceptionHandler, OriginVerifyFilter, AwsConfig
backend/src/main/resources/  application.yml, application-local.yml, application-aws.yml, db/migration/V1__init.sql
frontend/src/  api/{client,types}.ts, auth/AuthContext.tsx, pages/{LoginPage,DashboardPage}.tsx, components/*
deploy/run-backend.sh        runs ON the EC2 instance
infra/                       numbered AWS scripts, lib.sh, cloudfront/spa-rewrite.js, tests
.github/workflows/           ci.yml, deploy.yml
```

## 4. Data model (`V1__init.sql`, the only migration)

| Table | Columns of note | Constraints |
|---|---|---|
| `users` | id, email, password_hash (BCrypt), created_at | email UNIQUE |
| `domains` | id, user_id, hostname, port (default 443), created_at | FK user `ON DELETE CASCADE`; UNIQUE (user_id, hostname, port); index on user_id |
| `check_results` | id, domain_id, checked_at, status, not_after, issuer, subject, error_message | FK cascade; index (domain_id, checked_at DESC). Append-only: one row per check, grows daily |
| `alerts_sent` | id, domain_id, cert_not_after, threshold_days, sent_at | FK cascade; UNIQUE (domain_id, cert_not_after, threshold_days) |

Conventions to preserve:
- Schema is owned by Flyway; Hibernate runs `ddl-auto=validate`. Change the schema with a new `V2__...sql`, never by editing V1 or relying on Hibernate.
- JPA relations are mapped **from the child side only** (`@ManyToOne(fetch = LAZY)` on `Domain.user`, `CheckResult.domain`, `AlertSent.domain`). There are deliberately **no** `@OneToMany` collections and no cascade/orphanRemoval; deletes rely on DB `ON DELETE CASCADE`. Do not add mapped collections.
- Entities have id-based `equals` and constant `hashCode`; `open-in-view` is off.
- `CheckStatus` is stored (string) as OK / EXPIRING / EXPIRED / UNREACHABLE. `PENDING` exists only in API output (a domain with no result yet).

## 5. How the backend works

### 5.1 Request security
Filter order for every request: `OriginVerifyFilter` (highest precedence) -> Spring Security chain -> controllers.

- `SecurityConfig`: stateless, CSRF disabled (bearer tokens, no cookies). `POST /api/auth/login` and `/actuator/health(/**)` are public; everything else needs a valid JWT. The JWT key is `app.jwt.secret`; startup fails if it is under 32 bytes.
- `AuthController.login`: looks up the user by email and runs `BCrypt.matches` against a fixed dummy hash when the email is unknown (equalises timing). Failure always throws `BadCredentialsException` -> generic 401 "Invalid email or password".
- `JwtService.issue`: HS256, `sub` = user id, TTL `app.jwt.ttl` (default 1 h). Returns `{token, expiresAt}`.
- Controllers read the user id from `jwt.getSubject()`. **Ownership is enforced inside queries** (`findByIdAndUserId`); someone else's id yields 404, not 403.
- `AdminSeeder` (ApplicationRunner): requires `app.admin.email` and `app.admin.password` (startup fails if blank), creates the user only if absent.
- `OriginVerifyFilter`: active only when `app.origin-verify.secret` is non-empty (AWS). Requires header `X-Origin-Verify` equal to the secret (constant-time compare), else 403 `application/problem+json`. `/actuator/health` is exempt so the deploy script can poll localhost. Locally and in most tests the secret is empty so the filter is off.
- Errors are RFC 7807 `ProblemDetail` via `GlobalExceptionHandler`: `InvalidTargetException`/`DomainLimitExceededException` -> 422, `DuplicateDomainException` -> 409, `DomainNotFoundException` -> 404. The frontend reads `detail` from these.

### 5.2 API surface
| Method, path | Auth | Behaviour |
|---|---|---|
| `POST /api/auth/login` | no | `{email,password}` -> `{token,expiresAt}` |
| `GET /api/domains?page&size` | JWT | Paged dashboard rows (`{items,page,size,total}`); size clamped 1..100, default 20; ordered by hostname |
| `POST /api/domains` | JWT | `{hostname, port?}` -> 201 `DomainView` with status `PENDING` |
| `DELETE /api/domains/{id}` | JWT | 204; 404 if not the caller's |
| `GET /actuator/health` | no | Only actuator endpoint exposed. Mail health indicator is disabled so an SMTP outage cannot report DOWN |

### 5.3 Adding a domain (`DomainService.add`)
1. `TargetValidator.validate` runs **before** any transaction (it does DNS; no DB connection is held).
2. A short `TransactionTemplate` transaction: enforce `app.domain.max-per-user` (default 50, else 422), reject duplicates (409), `saveAndFlush`, publish `DomainAddedEvent`.
3. A `DataIntegrityViolationException` (race on the unique key) is mapped to 409.
4. The event is consumed by `CheckOnAddListener`, an `@Async` `@TransactionalEventListener(AFTER_COMMIT)`, so the first check starts only once the row is committed and does not block the HTTP response. The client therefore sees `PENDING` first.

### 5.4 SSRF guard (`TargetValidator`)
Users choose hostnames the server will connect to, so every validation and every check goes through it.
- Normalise: lowercase, strip one trailing dot, require at least one dot, length <= 253, each label `[a-z0-9]([a-z0-9-]*[a-z0-9])?` and <= 63. A numeric last label means an IPv4 literal and is rejected: **DNS names only**.
- Port must be in `app.domain.allowed-ports` (default `[443]`); a null port means 443.
- Resolve via the injected `Function<String, InetAddress[]>` bean (`HostResolverConfig`). **Every** returned address must be public: rejects any-local, loopback, link-local (incl. 169.254.169.254), site-local, multicast, 0/8, CGNAT 100.64/10, 198.18/15, >=240/4, and IPv6 unique-local fc00::/7 (IPv4-mapped IPv6 is unwrapped by `InetAddress`).
- Returns `ResolvedTarget(hostname, address, port)`: the fetcher connects to that **IP** and sends the hostname as SNI, closing the DNS-rebinding gap between check and connect.
- Tests replace the resolver bean with `StubResolverConfig` (everything resolves to public 93.184.216.34) so they never touch real DNS.

### 5.5 Checking a certificate (`CheckService.check(domainId)`)
Called by the on-add listener, the daily job and the startup catch-up. Steps:
1. `findById`; empty result if the domain was deleted.
2. **No transaction open here.** Validate again (`TargetValidator`), then `CertificateFetcher.fetch` (the network handshake).
3. `TlsCertificateFetcher` opens a plain socket to the pinned IP with timeout `app.check.timeout` (default PT5S), wraps it in TLS with SNI, handshakes, reads the leaf cert's notAfter/issuer/subject. Its trust manager **trusts everything on purpose**: it only reads the cert and sends no data, and it must work for expired/self-signed certs, which are the cases to report. Expiry is judged by `StatusRule`, not the TLS stack.
4. `StatusRule`: `daysRemaining = floor((notAfter - now) / 1 day)` (negative once expired); status is EXPIRED if days < 0, EXPIRING if days <= 30, else OK.
5. Any `CertificateFetchException` or `RuntimeException` (including `InvalidTargetException`) becomes status `UNREACHABLE` with a truncated `error_message`. Issuer/subject are truncated to 512 chars (column width).
6. A short transaction saves the `CheckResult` (re-checking the domain still exists; a `DataIntegrityViolationException` from a concurrent delete is swallowed only if the domain is really gone, otherwise rethrown).
7. After saving, `AlertEvaluator.evaluate` runs outside the transaction.

### 5.6 Scheduling and concurrency
- `DailyCheckJob`: cron `app.check.cron` (default `0 0 6 * * *`, zone UTC) calls `CheckBatchRunner.checkAll()`.
- `StartupCatchUp`: on `ApplicationReadyEvent` (async) calls `checkStale(24h)`, i.e. domains with no result newer than 24 h, so a restart at 06:00 does not skip a day. Disabled with `app.check.catch-up-enabled=false` (tests do this).
- `CheckBatchRunner`: one virtual thread per domain, throttled by a `Semaphore(app.check.max-concurrency, default 10)`; the try-with-resources executor waits for all checks. A failing check is logged and does not stop the batch.
- `AsyncConfig` enables `@Async`. `ClockConfig` provides a UTC `Clock` bean that all time logic uses, so tests can substitute a fixed clock.
- Single-instance assumption: no distributed lock (ShedLock is the noted upgrade path).

### 5.7 Alerts (`AlertEvaluator`)
Runs after every saved result and **never throws** (a failed email must not break the batch).
1. Only OK or EXPIRING results are considered. EXPIRED/UNREACHABLE send nothing.
2. `days = StatusRule.daysRemaining`. Crossed thresholds = those of {30,14,7} with `days <= t` and no existing `alerts_sent` row for (domain, cert notAfter, t).
3. If any are crossed: load the domain and owner email (`findOwnerEmail`), send **one** email for the most urgent (smallest) crossed threshold.
4. Only **after a successful send**, write `alerts_sent` rows for **all** crossed thresholds in one transaction. So a domain first seen at 5 days left gets one email, not three; a failed send is retried on the next run; a renewed cert (new notAfter) starts fresh.
5. `AlertSender` is the seam: `SmtpAlertSender` (`@Profile("!aws")`, Mailpit locally) and `SesAlertSender` (`@Profile("aws")`, SES v2 API using the EC2 instance role, no SMTP credentials). Both wrap provider failures in `AlertSendException`. Subject: "Certificate for <host> expires in <n> days (<t>-day warning)".
6. `AlertSentRepository` uses an explicit `@Query` because a derived method name containing `CertNotAfter` is misparsed (`After` is a Spring Data keyword).

### 5.8 Dashboard query (`DashboardService`, `DomainRepository.findDashboardRows`)
One JPQL statement left-joins each domain to its latest result (`r.id = (select max(r2.id) ...)`) and projects directly into `DomainRow`, plus one count query: **2 statements per page**. This replaced an N+1 (22 statements for 20 domains); `DashboardQueryTest` asserts the statement count with Hibernate statistics (enabled in `application-test.yml`). Keep it a single projection query.

`DashboardService.toView`: no result -> status `PENDING`. Otherwise `daysRemaining` is recomputed from `notAfter` **now**, and for non-UNREACHABLE rows the status is also recomputed with `StatusRule`, so the badge never disagrees with "days left" when a daily run was missed.

### 5.9 Transactions rule of thumb
Services use `TransactionTemplate` for short, explicit transactions; network I/O (DNS, TLS handshake, email) never happens inside one. Preserve this when changing `DomainService`, `CheckService` or `AlertEvaluator`.

## 6. Configuration and profiles

| Profile | Where | Notes |
|---|---|---|
| (default) `application.yml` | everywhere | DB defaults point at `localhost:5433` (compose maps Postgres to host port 5433 because 5432 is often taken). `ddl-auto=validate`, Flyway on. |
| `local` | Docker Compose, dev | Dev-only admin `admin@example.com` / `change-me-local` and a dev JWT secret. Never expose to the internet. |
| `aws` | EC2 | **No default secrets.** `DB_URL/DB_USERNAME/DB_PASSWORD/APP_ALERT_FROM` required, plus `APP_JWT_SECRET`, `APP_ADMIN_EMAIL`, `APP_ADMIN_PASSWORD`, `APP_ORIGIN_VERIFY_SECRET`, `AWS_REGION` via relaxed binding. Missing values stop startup. Activates `SesAlertSender` and `AwsConfig`. |
| `test` | tests | See section 9. |

Tunables: `app.check.{cron,timeout,max-concurrency,catch-up-enabled}`, `app.domain.{max-per-user,allowed-ports}`, `app.jwt.{secret,ttl}`, `app.origin-verify.secret`, `app.alert.from`.

## 7. Frontend

- `api/client.ts`: single `request()` wrapper over `fetch`, relative paths (`/api/...`). Adds `Authorization: Bearer`; on 401 (except login) clears the token, calls the registered unauthorized handler and throws `ApiError`. Other non-2xx responses become `ApiError(status, problem.detail)`. The token is kept in memory with a `sessionStorage` fallback (`cw.token`); an httpOnly cookie would resist XSS better but needs CSRF handling (documented trade-off).
- `auth/AuthContext.tsx`: holds `token`, `login`, `logout`; registers the unauthorized handler so a 401 anywhere logs the user out.
- `App.tsx`: routes `/login` and `/` (guarded by `RequireAuth`, redirecting to `/login`); anything else redirects to `/`.
- `DashboardPage`: `useQuery(['domains'])` fetches page 0 size 100, and **polls every 10 s while any row is PENDING**, stopping once none are. Add/delete are mutations that invalidate the query.
- `AddDomainForm` (validates non-empty hostname, shows server `detail` messages), `DomainTable` (shows `host:port` when port is not 443, delete button), `StatusBadge`.
- `types.ts` mirrors the backend `DomainView` and `PageResponse`; keep them in sync by hand.
- Serving: in Docker/nginx (`frontend/nginx.conf`) `/api/` is proxied to `backend:8080` and other paths fall back to `index.html`. In AWS, CloudFront does this routing instead (section 8). Dev mode: `npm run dev` serves on :5173 and (per README) proxies `/api` to :8080.

## 8. Running and deploying

### Local (README has the commands)
`docker compose up --build`: app on :3000, Mailpit UI on :8025, API :8080, Postgres :5433. Backend tests need Docker (Testcontainers). Frontend: `npx vitest run && npx tsc --noEmit`.

### CI (`.github/workflows/ci.yml`)
Backend job: Temurin 25, `./mvnw -B verify`. Frontend job: Node 24, `npm ci`, `tsc --noEmit`, `npm run lint` (oxlint), `vitest run`, `npm run build`. Also `workflow_call`-able; the deploy workflow reuses it.

### AWS architecture (Plan 2; designed, not provisioned)
```
Browser -> CloudFront --default behaviour--> private S3 bucket (SPA; viewer-request function rewrites extensionless paths to /index.html)
                      \--/api/* and /actuator/health--> EC2 :80 (Docker, Spring profile aws) -> RDS Postgres (private)
                                                         |-> SES API (instance role)
```
- CloudFront adds secret header `X-Origin-Verify` to origin requests; EC2's security group admits port 80 only from the CloudFront managed prefix list (and the filter in 5.1 proves the request came through *this* distribution). No SSH; management is via SSM. IMDSv2.
- `infra/cloudfront/spa-rewrite.js`: CloudFront Function that rewrites any URI whose last path segment has no `.` to `/index.html`. It is attached to the S3 behaviour only, deliberately instead of distribution-wide custom error pages, which would turn API 401/404 into `index.html` with 200.
- `infra/` scripts, run in order: `00-preflight` (read-only), `01-budget` ($5 budget alert, first resource), `02-secrets` (SSM SecureStrings), `03-network-db`, `04-ecr-iam-ec2`, `05-s3-cloudfront`, `06-ses` (sandbox; sender = recipient = `ADMIN_EMAIL`), `07-github-oidc`, `99-teardown` (typed confirmation per resource). Config comes from `infra/config.env` (copy `config.env.example`; git-ignored); created IDs persist in `infra/.state.env`.
- `infra/lib.sh` safety model: mutating calls go through `run`/`capture`, which print the exact command and skip execution when `DRY_RUN` is set; read-only lookups use `aws_read`/`exists`; secrets pass via `file://` temp files and never appear in output. Never add `set -x`.
- `deploy/run-backend.sh <image-tag>` (on the instance): reads secrets from SSM, pulls the ECR image (an unknown tag leaves the running release untouched), starts the container (`-e NAME` without value so secrets stay off the command line), waits up to 120 s for `/actuator/health` = UP, then records `image-tag` (and `image-tag-previous`) in SSM. On failure it restarts the previous tag and exits non-zero.
- `.github/workflows/deploy.yml` (push to `main`): runs CI, assumes an AWS role through GitHub OIDC (no stored keys; role trust is limited to this repo's `main`), builds/pushes the image tagged with the commit SHA, runs the deploy script via SSM Run Command (polls up to 6 min), builds the frontend, `s3 sync --delete`, invalidates CloudFront, then smoke-tests `/actuator/health` and `/`. Needs repository variables `AWS_REGION, AWS_ROLE_ARN, ECR_REPO_URI, EC2_INSTANCE_ID, S3_BUCKET, CF_DISTRIBUTION_ID, CF_DOMAIN`.

## 9. Testing approach

About 100 tests (README: 86 backend, 12 frontend), plus shell/node tests for Plan 2.
- `PostgresIntegrationTest`: base class, `@SpringBootTest` + profile `test`, one shared Postgres 16 Testcontainer for the whole run, wired by `@DynamicPropertySource`. Integration tests extend it.
- `application-test.yml`: known admin/JWT, catch-up off, cron disabled (tests call `DailyCheckJob.run()` directly), SMTP pointed at port 1 (nothing listens, so unintended email fails fast), Hibernate statistics on.
- Fakes and helpers: `StubResolverConfig` (no real DNS), `TlsTestServer` + `TestCertificates` (in-process TLS server with valid, self-signed and expired certs, BouncyCastle), real SMTP test against Mailpit.
- Notable tests: `DashboardQueryTest` (statement count), `EndToEndTest` (full flow), `SchemaMappingTest` (entities vs Flyway schema), `OriginVerifyFilterTest`/`OriginVerifyDisabledTest`, `AwsProfileWiringTest` (right `AlertSender` per profile), `SecurityConfigSecretTest`, `SesAlertSenderTest` (mocked client, failure mapping).
- Plan 2 scripts: `deploy/test/run-backend.test.sh` (stub `aws/docker/curl/sleep` on PATH: healthy, rollback, no secret leakage, usage), `infra/test/dry-run.test.sh` (DRY_RUN produces no mutating calls and prints required flags), `infra/cloudfront/spa-rewrite.test.js` (`node --test infra/cloudfront`).

## 10. Environment gotchas
- Docker Desktop must be running for backend tests.
- Host port 5432 is taken locally; compose uses 5433.
- `npm` needs `--cache <scratch dir>` on this machine because `~/.npm` contains root-owned files.
- AWS CLI is not installed/configured. Do not create or change any AWS resource without the user approving the exact commands; always run infra scripts with `DRY_RUN=1` first.
- Stay on the current model; the user does not want expensive models used, even for reviews.

## 11. Where to start for common changes
- New API field on the dashboard: `DomainRow` (projection) -> `DomainRepository.findDashboardRows` -> `DomainView`/`DashboardService.toView` -> `frontend/src/api/types.ts` -> `DomainTable`.
- New alert rule or channel: `AlertEvaluator` (rules) or a new `AlertSender` implementation behind a profile.
- New schema: add `V2__*.sql`, update the entity, keep `ddl-auto=validate` passing (`SchemaMappingTest`).
- Anything that connects to a user-supplied host: it must go through `TargetValidator` and connect to the returned IP.
- Always add tests first (project uses TDD; plans in `docs/superpowers/plans/` show the red/green/commit rhythm and commit-message style `feat:`, `fix:`, `test:`, `ci:`).
