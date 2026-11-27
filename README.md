# Certificate Expiry Watcher

Monitors the TLS certificates of domains you care about and emails you **30, 14 and 7 days** before they expire.
A daily job checks every domain, results are stored in Postgres, and a React + TypeScript dashboard shows the status.

![CI](https://github.com/abhishekharis/certificate-watcher/actions/workflows/ci.yml/badge.svg)

## What it does

- **Log in** (JWT) as the seeded admin and manage a list of domains.
- **Add a domain** and it is checked within seconds (status shows *Checking…* until the first result arrives).
- **Daily check** at 06:00 UTC, plus a catch-up on startup for anything not checked in the last 24 hours.
- **Alerts**: one email per run for the most urgent threshold crossed, never repeated for the same certificate;
  a renewed certificate starts fresh.
- **Dashboard**: status (OK / Expiring soon / Expired / Unreachable), days left, expiry date, issuer, last check.

## Architecture

```
Browser -> nginx (SPA + /api proxy) -> Spring Boot -> Postgres
                                            |-> SMTP (Mailpit locally)
```

Backend: Java 25, Spring Boot 4, Maven. Package by feature:

| Package | Responsibility |
|---|---|
| `auth` | login, JWT issue/verify, security filter chain, admin seeding |
| `domain` | domain CRUD, hostname validation + SSRF guard, dashboard query |
| `check` | TLS certificate fetch, status rule, check service, scheduler, batch runner |
| `alert` | threshold logic, de-duplication, email sending |

Only two interfaces exist, at the two seams that touch the outside world: `CertificateFetcher` (the network) and
`AlertSender` (email). Everything else is a plain Spring class, which keeps the tests simple.

## Run it

Needs Docker.

```bash
docker compose up --build
```

| What | Where |
|---|---|
| App | http://localhost:3000 (sign in: `admin@example.com` / `change-me-local`) |
| Sent emails (Mailpit) | http://localhost:8025 |
| API directly | http://localhost:8080 |
| Postgres | `localhost:5433` (user/password/db: `certwatcher`) |

These development-only credentials are set in `docker-compose.yml` (not in the application itself, which has no default secrets and refuses to start without them). Never expose this stack to the internet.

### Development mode

```bash
docker compose up -d postgres mailpit          # dependencies only
cd backend && APP_ADMIN_EMAIL=admin@example.com APP_ADMIN_PASSWORD=change-me-local \
  APP_JWT_SECRET=local-dev-secret-change-me-at-least-32-bytes ./mvnw spring-boot:run
cd frontend && npm install && npm run dev      # http://localhost:5173, /api proxied to :8080
```

### Tests

```bash
cd backend && ./mvnw verify        # needs Docker (Testcontainers starts Postgres and Mailpit)
cd frontend && npx vitest run && npx tsc --noEmit
```

## Design decisions worth reading

### JPA mapping
- Relationships are mapped **from the child side only**: `@ManyToOne(fetch = LAZY)` on `Domain.user`,
  `CheckResult.domain` and `AlertSent.domain`. `@ManyToOne` defaults to EAGER, so LAZY is set explicitly.
- There are **no mapped collections** (`User.domains`, `Domain.checkResults`). `check_results` grows every day without
  bound; a mapped collection invites accidental loading. Access goes through repository queries instead.
  The relationship is still one-to-many in the database.
- No `CascadeType.REMOVE`/`orphanRemoval` on large sets: foreign keys use `ON DELETE CASCADE`.
- Schema is owned by Flyway; Hibernate only validates it (`ddl-auto=validate`). `open-in-view` is off.
- Postgres does not index foreign keys automatically, so the migration adds `domains(user_id)` and
  `check_results(domain_id, checked_at DESC)`.

### The N+1 problem (see the git history)
The dashboard needs each domain's latest result. The first implementation loaded domains, then queried the latest
result per domain: **22 statements for 20 domains**. A Hibernate-statistics test asserts the statement count; commit
`test: demonstrate N+1 on dashboard` is red on purpose, and the next commit replaces it with one JPQL query that
left-joins each domain to its latest result and projects straight into a DTO: **2 statements** (page + count).

### Transactions
`@Transactional` lives on services. The TLS handshake **never runs inside a transaction**: the check service fetches
first and opens a short transaction only to save the result, so a slow or hanging server can't tie up a database
connection. DNS resolution during "add domain" is likewise done before the transaction opens.

### Security
- **JWT**: HS256, 1-hour expiry, via Spring Security's resource server. Sessions are stateless and CSRF is disabled
  because the API uses bearer tokens that browsers don't attach automatically.
- **Token storage**: the frontend keeps the token in memory with a `sessionStorage` fallback. An httpOnly cookie would
  resist XSS better but needs CSRF handling; that is the known trade-off.
- **SSRF guard** (users supply hostnames the server connects to): only DNS names (no IP literals), only allowlisted
  ports (default 443), and *every* resolved address must be public (loopback, private, link-local incl.
  `169.254.169.254`, CGNAT, unique-local and IPv4-mapped forms are rejected). The checker then connects to the
  **resolved IP** while sending the hostname as SNI, so DNS can't change between "check" and "connect" (DNS rebinding).
- **The trust-all TLS manager** in `TlsCertificateFetcher` is deliberate: the fetcher only *reads* the certificate (it
  must work for expired and self-signed ones, which are exactly the cases we want to report) and sends no data. Expiry
  is judged by our own `StatusRule`, not by the TLS stack.
- Ownership is enforced in queries (`findByIdAndUserId`); another user's id returns 404.

### Alerts
Thresholds 30/14/7. For a result with `d` days left, the crossed thresholds are those with `d <= t` that haven't been
sent for this certificate (`alerts_sent` has a unique key on domain + certificate expiry + threshold). One email is
sent for the most urgent crossed threshold, then all crossed thresholds are recorded, so a domain first seen at
5 days left gets one email, not three. The row is written only after the send succeeds, so a failed send is retried on
the next run. EXPIRED and UNREACHABLE results show on the dashboard but don't send emails (yet).

## Tests

About 100 tests (86 backend, 12 frontend): unit tests (JUnit 5, Mockito, AssertJ), JPA/MVC integration tests on a real Postgres via
Testcontainers, a TLS fetcher test against an in-process TLS server with self-signed and expired certificates
(BouncyCastle), a real SMTP test against Mailpit, the N+1 statement-count test, a full end-to-end flow, and Vitest +
React Testing Library on the frontend.

## Known limits / next steps

- Single admin user (the schema already has `domains.user_id`, so multi-user needs registration and nothing else).
- No check-history UI (the data is stored), no "check now" button, no refresh tokens, no login attempt limiter.
- No alerts for UNREACHABLE/EXPIRED, no distributed scheduler lock (single instance; ShedLock is the upgrade path).
- AWS deployment (EC2, RDS, S3, CloudFront, SES) is planned separately; see `docs/superpowers/specs/`.
