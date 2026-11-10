# Certificate Expiry Watcher — Design Spec

Date: 2026-11-10
Status: Draft for review (revised after self-review: check-on-add, PENDING status, port restriction, startup catch-up, two-plan split)

## 1. Purpose and success criteria

A portfolio project (target: about 10 hours for the MVP; a guideline to aim for, not a hard limit) that closes skill gaps for a Java/Spring Boot, AI-enabled role. It monitors the TLS certificates of domains the admin cares about and emails warnings 30, 14 and 7 days before expiry.

Skills it must demonstrate: Spring Boot, real Java (collections, streams, exceptions, Maven), Spring Data JPA/Hibernate on Postgres (relationships, transactions, N+1), JUnit and Mockito, Spring Security with JWT, TypeScript in React, and deploying on AWS (EC2, RDS, S3, CloudFront, SES, SSM), plus GitHub Actions CI/CD.

Success means:
- The admin logs in, manages domains, sees live status, and receives each alert once per threshold per certificate.
- The author can explain every design choice in an interview (layering, JPA mapping, transactions, N+1 fix, security config, test strategy).
- The repo has clean structure, a strong test suite, green CI, a README and a live CloudFront URL.

Constraints: public TLS data and original code only (no Velocis code); AWS resources created only after explicit approval of the exact commands.

## 2. Scope

### In the MVP
1. Auth: one seeded admin, JWT login, Spring Security.
2. Domain management: add, list, delete, with input validation and an SSRF guard.
3. Certificate checker: TLS handshake reads expiry, issuer, subject.
4. Daily scheduler.
5. Alerts at 30, 14 and 7 days, deduplicated.
6. React + TypeScript dashboard.
7. Flyway migrations, Dockerfile, Actuator health, global error handler, secrets via configuration.
8. Tests: JUnit, Mockito, Testcontainers, Vitest.
9. GitHub Actions CI and CD to AWS.

### Optional
- "Check now" endpoint and button (first to cut).

### Post-MVP (not designed here)
User registration and multi-user ownership, check-history UI, custom domain with ACM, Terraform, alerts for UNREACHABLE/EXPIRED, refresh tokens, OpenAPI-generated types, Spring AI/RAG, messaging, microservices.

## 3. Architecture

```
Browser -> CloudFront -+- /*      -> S3 (React + TS static build)
                       +- /api/*  -> EC2 (Spring Boot container) -> RDS Postgres
                                              +-> SES (email)
```

Monorepo: `backend/`, `frontend/`, `infra/`, `docker-compose.yml`, `.github/workflows/`, `docs/`.
Backend: Java 25, Spring Boot, Maven (with wrapper), package by feature:

- `auth`: login endpoint, JWT issue/verify (Spring `oauth2-resource-server` with Nimbus), `SecurityFilterChain`, BCrypt.
- `domain`: domain CRUD, hostname validation, SSRF guard.
- `check`: `CertificateFetcher` interface and TLS implementation, check service, `CheckResult` storage, daily `@Scheduled` job.
- `alert`: threshold logic, dedup, `AlertSender` interface with an SMTP implementation (local, Mailpit) and an SES SDK implementation (`aws` profile).

Only two interfaces exist as seams: `CertificateFetcher` and `AlertSender`. Everything else is plain Spring classes.

## 4. Data model (Flyway-managed)

- `users(id, email, password_hash, created_at)`. One admin is seeded from environment variables.
- `domains(id, user_id -> users, hostname, port default 443, created_at)`, unique on `(user_id, hostname, port)`.
- `check_results(id, domain_id -> domains, checked_at, status, not_after, issuer, subject, error_message)`. Status is OK, EXPIRING, EXPIRED or UNREACHABLE. (PENDING is derived: a domain with no result row.)
- `alerts_sent(id, domain_id -> domains, cert_not_after, threshold_days, sent_at)`, unique on `(domain_id, cert_not_after, threshold_days)`. The unique key guarantees dedup and resets naturally when a certificate is renewed.
- Indexes: `domains(user_id)`, `check_results(domain_id, checked_at DESC)`.
- Foreign keys use `ON DELETE CASCADE`.

### JPA mapping rules
- Relationships are mapped from the child side only: `@ManyToOne(fetch = LAZY)` on `Domain.user`, `CheckResult.domain`, `AlertSent.domain`.
- No mapped collections (`User.domains`, `Domain.checkResults`). `check_results` grows without bound; access goes through repository queries. This choice is documented in the README.
- No `CascadeType.REMOVE` or `orphanRemoval` on large sets.
- No Lombok `@Data` on entities. `equals`/`hashCode` use id only; `toString` excludes relations.
- `BIGINT` identity ids, `Instant` mapped to `timestamptz`, `@Enumerated(STRING)`.
- `ddl-auto=validate`, `open-in-view=false`.

### Dashboard query and N+1
Build the naive version first (one query for domains, one per domain for the latest result). A test using Hibernate statistics asserts the query count. Then replace it with a single query returning a DTO projection of the latest result per domain, and the test proves N+1 queries drop to 1.

### Transactions
- `@Transactional` on service methods only; `readOnly = true` for queries.
- The TLS handshake runs outside any transaction. The check service fetches, then opens a short transaction only to save the result.

## 5. Certificate checking

### CertificateFetcher
- Opens a TLS socket with SNI set, 5-second connect and read timeouts, reads the leaf certificate's `notAfter`, issuer and subject, then closes. No application data is sent.
- Uses a trust-all `TrustManager` only to be able to read expired or self-signed certificates; expiry is evaluated by our own code. This is commented clearly in code.
- Handshake or connection failure yields an UNREACHABLE result with the error message.

### SSRF guard
- Resolves the hostname once and rejects loopback, private, link-local (including `169.254.169.254`, the AWS metadata endpoint) and wildcard addresses.
- Connects to the resolved IP while sending the original hostname as SNI, closing the DNS-rebinding gap.
- Port restriction: only ports in an allowlist (default 443; configurable, e.g. 443, 8443) are accepted, so the app cannot be used to probe arbitrary ports on public hosts.
- Cap: at most 50 domains per user (configurable); exceeding it returns a 422 problem detail.
- Runs when a domain is added and again at every check.

### Status rule
Days remaining below 0 is EXPIRED; 30 or fewer is EXPIRING; otherwise OK. A domain with no result yet is PENDING (dashboard only; not stored as a `check_results` row).

### Scheduler
- Daily `@Scheduled` cron at 06:00 UTC loads all domains and checks them concurrently on virtual threads, capped at about 10 at once. One failure never stops the others.
- Per domain: fetch (no transaction), save `CheckResult` (short transaction), evaluate alerts.
- Single-instance deployment, so no distributed lock is needed (ShedLock is the documented upgrade path).
- Check on add: `POST /domains` saves the domain, then triggers an asynchronous check (after the transaction commits) so the dashboard gets a real status within seconds instead of waiting for the next daily run. The dashboard shows PENDING until the first result arrives.
- Startup catch-up: when the application is ready, any domain with no result in the last 24 hours is checked, so a restart at 06:00 does not skip a day.

## 6. Alert rules

- For a result with `d` days remaining, the crossed thresholds are those `t` in {30, 14, 7} where `d <= t` and no `alerts_sent` row exists for `(domain, not_after, t)`.
- If any are crossed, send one email for the most urgent threshold, then record all crossed thresholds. A domain added at 5 days left gets one email.
- Send first, insert the `alerts_sent` rows only on success. A failed send is retried at the next daily run.
- Recipient: the admin's email. UNREACHABLE and EXPIRED results appear on the dashboard but send no email in the MVP.

## 7. REST API (all under `/api`, JSON)

- `POST /auth/login`: public; email and password in, JWT out.
- `GET /domains?page=&size=`: each domain with latest status, days remaining, expiry date, issuer, last-checked time (the dashboard query).
- `POST /domains`: hostname and optional port; validated (port allowlist, per-user cap), SSRF-guarded; triggers an asynchronous first check.
- `DELETE /domains/{id}`.
- `POST /domains/{id}/check`: optional "check now".
- `/actuator/health`: public, used by the deploy.
- Ownership is enforced in every query (`findByIdAndUserId`); another user's id returns 404.
- Errors: global `@ControllerAdvice` returning RFC 7807 problem details.

## 8. Authentication

- HS256 JWT, secret from configuration, 1-hour expiry, no refresh tokens (expiry returns the user to login).
- Stateless sessions. CSRF disabled, with a comment explaining that bearer tokens are not sent automatically by browsers.
- Generic 401 on login failure. A simple in-memory attempt limiter is a small addition.
- Frontend keeps the token in memory with a `sessionStorage` fallback. The README records the httpOnly-cookie alternative and its CSRF tradeoff.

## 9. Frontend

Vite, React, TypeScript in strict mode, React Router, TanStack Query. Hand-written API types mirror backend DTOs.

- Pages: Login; Dashboard (status table with colored badges, days remaining, add-domain form, delete).
- A typed `apiClient` attaches the bearer token and redirects to login on 401.
- Vitest and React Testing Library cover login, table rendering and the add-domain form.

## 10. AWS deployment

- Network and data: RDS Postgres 16 on `db.t4g.micro`, private, single-AZ, reachable only from the EC2 security group. EC2 is `t3.micro` if the console marks it free-tier eligible in the chosen region (otherwise `t3.small`). With 1 GB of memory, the container sets a JVM heap limit (for example `-Xmx512m`) and the fit is verified during deploy.
- Entry: private S3 bucket behind CloudFront with Origin Access Control; CloudFront routes `/api/*` to EC2 on the default `*.cloudfront.net` URL.
- Origin protection: the EC2 security group allows only CloudFront's managed prefix list, and the backend verifies a secret `X-Origin-Verify` header.
- Known limit: CloudFront to EC2 is plain HTTP within AWS because a public certificate requires a domain. A custom domain with ACM is the documented fix.
- Secrets: SSM Parameter Store SecureStrings (JWT secret, DB password). The EC2 instance role has least-privilege access to SSM and SES.
- Email: SES in sandbox mode with the admin address verified; the SES-SDK `AlertSender` uses the instance role, so no SMTP credentials are stored.
- Cost: the author checks the account's free-tier status first (Billing, then Free Tier). Accounts created on or after 2025-07-15 get a free plan with credits for up to 6 months; older accounts get the 12-month allowance. Credit amounts reported by third-party sources vary ($100 to $200), so they are verified in the console. S3, CloudFront, SES, SSM and GitHub Actions cost little or nothing at this scale; EC2 and RDS are the main cost once credits end (roughly $25 to $35 a month, an unverified estimate). `infra/README` includes a teardown checklist.
- First AWS step: create a billing budget with an email alert at $5, before creating any other resource.
- Resource creation happens only after the author approves the exact commands.

## 11. CI/CD (GitHub Actions)

- Pull requests: backend job (JDK 25, `mvn verify`, Testcontainers) and frontend job (`tsc`, lint, Vitest, build).
- Pushes to `main`: the same checks, then deploy. The backend image goes to ECR and is deployed through SSM Run Command (no open SSH). The frontend goes to S3 with a CloudFront invalidation.
- GitHub authenticates to AWS with an OIDC role; no long-lived keys.
- The first deploy is manual to debug it, then automated.

## 12. Testing strategy

- Unit: JUnit 5, Mockito, AssertJ. Alert logic with a fake fetcher and fake sender, covering threshold boundaries (exactly 30, 14, 7 days), dedup and renewal reset.
- Fetcher: tests against an in-process TLS server using self-signed and expired certificates.
- Slices: `@DataJpaTest` and `@WebMvcTest` (with security) on Testcontainers Postgres.
- N+1: Hibernate-statistics test asserting the query count before and after the fix.
- Integration: one `@SpringBootTest` end-to-end flow (login, add a domain, run a check with a fake fetcher, assert the alert).
- Frontend: Vitest and React Testing Library.

## 13. Build order and time target (about 10 hours, a guideline)

The work is split into two implementation plans so that a working, tested MVP exists before any AWS work begins.

### Plan 1: Application and CI (about 7.5 h)
1. Scaffold, pinned Spring Boot version supporting Java 25, Flyway, entities, Testcontainers: 1 h
2. Auth: 1 h
3. Domain CRUD, SSRF guard, port allowlist and cap: 1.25 h
4. Fetcher, checks, check-on-add, startup catch-up, dashboard query: 1.75 h
5. Scheduler and alerts with Mailpit: 1 h
6. Frontend (including PENDING status): 1.75 h
7. CI (GitHub Actions, tests only): 0.5 h

Done when: `docker compose up` runs the full stack locally, all tests pass in CI, and the README explains the design.

### Plan 2: AWS deployment (about 2.5 h)
8. Billing alert and free-tier check, then AWS resources (VPC rules, RDS, EC2, S3, CloudFront, SSM, SES), created only after approval of the exact commands: 1.5 h
9. SES `AlertSender` implementation and `aws` profile: 0.5 h
10. CD workflow (OIDC, ECR, SSM Run Command, S3 sync, invalidation): 0.5 h

Fallback: if the full layout runs long, deploy a single EC2 with Docker Compose first and move to RDS and S3 afterwards.

The total (about 10 h) is a target. If a step overruns, extend it rather than cut quality; the first things to cut are "check now" and non-essential polish.

## 14. Resolved decisions

| Question | Decision |
|---|---|
| Users | Single admin, with `domains.user_id` FK from day one |
| Local email | Spring Mail with Mailpit |
| Code layout | Package by feature, interfaces only for `CertificateFetcher` and `AlertSender` |
| Build tool | Maven with wrapper |
| Scheduling | In-process `@Scheduled`, single instance |
| Deploy | EC2 + RDS + S3 + CloudFront, default cloudfront.net URL |
| AWS setup | Console/CLI first, Terraform post-MVP |
| Token storage | In memory with `sessionStorage` fallback |
