# Certificate Expiry Watcher — Plan 1: Application and CI

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the complete Certificate Expiry Watcher application (Spring Boot backend, React + TypeScript frontend, Docker Compose stack, GitHub Actions CI) so that `docker compose up` runs it locally and CI is green. No AWS work (that is Plan 2).

**Architecture:** One Spring Boot app, package by feature (`auth`, `domain`, `check`, `alert`), with interfaces only at two seams (`CertificateFetcher`, `AlertSender`). Postgres via Flyway; JWT via Spring Security's resource server. React/Vite frontend talks to `/api`.

**Tech Stack:** Java 25, Spring Boot 3.5.x (latest patch, must be 3.5.7 or later for Java 25), Maven wrapper, Spring Data JPA/Hibernate, Flyway, Postgres 16, Spring Security + Nimbus JWT, Spring Mail, JUnit 5, Mockito, AssertJ, Awaitility, Testcontainers, BouncyCastle (test only), Vite, React, TypeScript (strict), TanStack Query, React Router, Vitest, React Testing Library, Docker Compose, Mailpit, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-11-10-certificate-watcher-design.md` (read it first; section numbers below refer to it).

## Global Constraints

- Java 25; Maven only through the wrapper (`./mvnw`); base package `dev.certwatcher`; code lives in `backend/`, `frontend/`, `docker-compose.yml`, `.github/workflows/`.
- Package by feature. Only two interfaces as seams: `CertificateFetcher`, `AlertSender`. No other speculative interfaces.
- JPA: `@ManyToOne(fetch = LAZY)` on the child side only (`Domain.user`, `CheckResult.domain`, `AlertSent.domain`); no mapped collections; no `CascadeType.REMOVE` / `orphanRemoval`; no Lombok; `equals`/`hashCode` on id only; `toString` excludes relations; `BIGINT` identity ids; `Instant` ↔ `timestamptz`; `@Enumerated(STRING)`; `spring.jpa.hibernate.ddl-auto=validate`; `spring.jpa.open-in-view=false`.
- Schema only through Flyway; foreign keys `ON DELETE CASCADE`; indexes `domains(user_id)` and `check_results(domain_id, checked_at DESC)`.
- `@Transactional` on service methods only, `readOnly = true` for queries. The TLS handshake never runs inside a transaction.
- TLS fetch: SNI set, 5-second connect and read timeouts, trust-all `TrustManager` used only to read the certificate (comment why), no application data sent.
- SSRF guard: reject loopback, private, link-local (incl. `169.254.169.254`), wildcard, multicast and IPv4-mapped equivalents; connect to the resolved IP with the hostname as SNI; port allowlist default `443` (config `app.domain.allowed-ports`); cap 50 domains per user (`app.domain.max-per-user`).
- Status rule: days remaining < 0 EXPIRED; ≤ 30 EXPIRING; otherwise OK; a domain with no result is PENDING (derived, never stored).
- Alert thresholds {30, 14, 7}; one email per run for the most urgent crossed threshold; record all crossed thresholds; send first, insert `alerts_sent` rows only on success; no email for EXPIRED or UNREACHABLE.
- Scheduler: cron `0 0 6 * * *` zone UTC (`app.check.cron`); concurrency cap 10 on virtual threads; check on add (async, after commit); startup catch-up for domains with no result in 24 h.
- Auth: HS256 JWT, secret from `app.jwt.secret` (≥ 32 bytes), TTL 1 h (`app.jwt.ttl`), `sub` = user id; stateless; CSRF disabled with an explanatory comment; generic 401 on login failure; ownership enforced with `findByIdAndUserId` (other user's id → 404).
- Errors: global `@RestControllerAdvice` returning RFC 7807 `ProblemDetail`.
- Public endpoints: `POST /api/auth/login`, `/actuator/health`. Everything else needs a bearer token.
- Frontend: TypeScript `strict: true`; token in memory with `sessionStorage` fallback; typed `apiClient`; 401 → login.
- Public TLS data and original code only (no Velocis code). No AWS resources or AWS SDK in this plan. "Check now" endpoint/button is out of scope.

## Review Focus

Inputs the spec implies but no obvious test covers, most likely first. Each has a pinned test in the task named.

1. Hostname forms: `https://Example.COM/path`, `Example.COM.`, whitespace, `1.2.3.4`, `[::1]`, over-long labels → normalize (lowercase, strip trailing dot) or reject with 400/422; IP literals are rejected. (Task 3)
2. DNS answers mixing public and private addresses, IPv4-mapped IPv6 (`::ffff:127.0.0.1`), `0.0.0.0`, `100.64.0.0/10` → rejected if any answer is non-public. (Task 3)
3. A server that accepts TCP but never completes the handshake, or a closed port → UNREACHABLE within the timeout, thread not blocked. (Task 4)
4. A domain deleted while its check is in flight → no exception, no orphan row. (Task 4)
5. SMTP down at send time → no `alerts_sent` rows, batch continues, next run retries. (Task 6)

---

## File Structure

```
backend/src/main/java/dev/certwatcher/
  CertWatcherApplication.java
  common/    GlobalExceptionHandler, ClockConfig, AsyncConfig
  auth/      User, UserRepository, AdminSeeder, JwtService, SecurityConfig, AuthController, LoginRequest, LoginResponse
  domain/    Domain, DomainRepository, DomainService, DomainController, TargetValidator, ResolvedTarget,
             DomainRow, DomainView, PageResponse, DomainAddedEvent, domain exceptions
  check/     CheckStatus, CheckResult, CheckResultRepository, CertificateFetcher, CertificateInfo, CertificateFetchException,
             TlsCertificateFetcher, StatusRule, CheckService, CheckBatchRunner, CheckOnAddListener, StartupCatchUp, DailyCheckJob
  alert/     AlertSent, AlertSentRepository, AlertSender, AlertMessage, AlertSendException, SmtpAlertSender, AlertEvaluator
backend/src/main/resources/ application.yml, application-local.yml, db/migration/V1__init.sql
backend/src/test/java/dev/certwatcher/ mirrors main, plus support/ (PostgresIntegrationTest, TestCertificates, TlsTestServer)
frontend/src/ api/ (types.ts, client.ts), auth/ (AuthContext.tsx), components/ (StatusBadge, DomainTable, AddDomainForm), pages/ (LoginPage, DashboardPage)
```

---

### Task 1: Backend scaffold, schema, entities, Testcontainers

**Files:**
- Create: `backend/` (generated), `backend/src/main/resources/db/migration/V1__init.sql`, `application.yml`, entities and repositories listed above, `backend/src/test/java/dev/certwatcher/support/PostgresIntegrationTest.java`, `backend/src/test/java/dev/certwatcher/SchemaMappingTest.java`, `docker-compose.yml` (postgres + mailpit only), `.gitignore`

**Interfaces:**
- Produces: entities `User(id, email, passwordHash, createdAt)`, `Domain(id, user, hostname, port, createdAt)`, `CheckResult(id, domain, checkedAt, status, notAfter, issuer, subject, errorMessage)`, `AlertSent(id, domain, certNotAfter, thresholdDays, sentAt)`; enum `CheckStatus {OK, EXPIRING, EXPIRED, UNREACHABLE}`; Spring Data repositories `UserRepository`, `DomainRepository`, `CheckResultRepository`, `AlertSentRepository`; test base class `PostgresIntegrationTest` (Testcontainers Postgres 16 with `@ServiceConnection`, singleton container).

- [ ] **Step 1: Generate the project.** From start.spring.io (`curl https://start.spring.io/starter.zip -d type=maven-project -d language=java -d javaVersion=25 -d bootVersion=<3.5.x latest> -d groupId=dev.certwatcher -d artifactId=backend -d packageName=dev.certwatcher -d dependencies=web,security,oauth2-resource-server,data-jpa,postgresql,flyway,validation,actuator,mail,testcontainers -o scratch.zip`), unzip into a new empty directory first, inspect it, then move into `backend/`. Add `org.flywaydb:flyway-database-postgresql`, test deps `awaitility` and `org.bouncycastle:bcpkix-jdk18on`, and `spring-boot-starter-test`. Run `./mvnw -q -DskipTests package` — expect BUILD SUCCESS on Java 25.
- [ ] **Step 2: Write the failing test** `SchemaMappingTest extends PostgresIntegrationTest` (`@SpringBootTest`): (a) persists user → domain → check result → alert sent and reads them back; (b) saving a second `AlertSent` with the same `(domain, certNotAfter, thresholdDays)` throws `DataIntegrityViolationException`; (c) after `domainRepository.deleteById(id)`, `flush()`, `clear()`, both `checkResultRepository.count()` and `alertSentRepository.count()` equal 0 (cascade at DB level); (d) application context starts with `ddl-auto=validate`.
- [ ] **Step 3: Run** `./mvnw -q -Dtest=SchemaMappingTest test`. Expected: FAIL (no tables/entities). If it fails with Docker error "client version … is too old", set `<testcontainers.version>` in the pom to the latest 1.21.x (≥ 1.21.4) and rerun.
- [ ] **Step 4: Implement** `V1__init.sql` with the four tables, unique constraints, cascades and both indexes exactly as in spec section 4; entities per the JPA rules in Global Constraints; repositories (no custom queries yet); `application.yml` (datasource from env with `localhost` defaults, `ddl-auto: validate`, `open-in-view: false`, Flyway on); `docker-compose.yml` with `postgres:16` and `axllent/mailpit` (SMTP 1025, UI 8025); `.gitignore` (`target/`, `node_modules/`, `dist/`, `.env`).
- [ ] **Step 5: Run** the test again. Expected: PASS.
- [ ] **Step 6: Commit** `git add -A && git commit -m "feat: backend scaffold, schema and entities"`

---

### Task 2: Authentication (seeded admin, JWT login, security chain)

**Files:**
- Create: `auth/AdminSeeder.java`, `auth/JwtService.java`, `auth/SecurityConfig.java`, `auth/AuthController.java`, `auth/LoginRequest.java`, `auth/LoginResponse.java`, `common/GlobalExceptionHandler.java`, `common/ClockConfig.java` (a `Clock` bean)
- Test: `auth/AuthControllerTest.java`

**Interfaces:**
- Consumes: `UserRepository.findByEmail(String): Optional<User>`.
- Produces: `JwtService.issue(User): LoginResponse`; `record LoginRequest(@Email @NotBlank String email, @NotBlank String password)`; `record LoginResponse(String token, Instant expiresAt)`; `GlobalExceptionHandler` (extended by later tasks); `Clock` bean; JWT `sub` is the user id as a string, read in controllers via `@AuthenticationPrincipal Jwt`.

- [ ] **Step 1: Write failing tests** (`@SpringBootTest @AutoConfigureMockMvc`, extends `PostgresIntegrationTest`, admin seeded from test properties): valid login → 200, token decodes with `sub` = admin id and `exp` ≈ now + 1 h; wrong password and unknown email → both 401 with the identical problem body; `GET /api/domains` with no token → 401; with a tampered token (flip a character) → 401; with an expired token (issued through `JwtService` with a clock in the past) → 401; `GET /actuator/health` → 200 without a token; seeding twice does not create a second user.
- [ ] **Step 2: Run** `./mvnw -q -Dtest=AuthControllerTest test`. Expected: FAIL.
- [ ] **Step 3: Implement.** `AdminSeeder` is an `ApplicationRunner` reading `app.admin.email` / `app.admin.password`, BCrypt-hashing, creating the user only if absent; startup fails if either is blank. `SecurityConfig`: stateless `SecurityFilterChain`, CSRF disabled (comment: bearer tokens are not sent automatically by browsers), permit the two public paths, `oauth2ResourceServer().jwt()`, `NimbusJwtEncoder`/`NimbusJwtDecoder` beans over an HMAC key from `app.jwt.secret` (HS256), `BCryptPasswordEncoder` bean. `AuthController` `POST /api/auth/login`. `GlobalExceptionHandler` maps validation → 400, bad credentials → 401, all as `ProblemDetail`. Add `app.admin.*` and `app.jwt.*` test properties.
- [ ] **Step 4: Run** the test. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -am "feat: JWT authentication with seeded admin"`

---

### Task 3: Domain management with SSRF guard

**Files:**
- Create: `domain/TargetValidator.java`, `domain/ResolvedTarget.java`, `domain/DomainService.java`, `domain/DomainController.java`, `domain/DomainAddedEvent.java`, `domain/PageResponse.java`, `domain/DomainView.java`, exceptions (`InvalidTargetException`, `DomainLimitExceededException`, `DuplicateDomainException`, `DomainNotFoundException`), `domain/DomainRepository.java` additions
- Modify: `common/GlobalExceptionHandler.java` (422 for invalid target and limit, 409 duplicate, 404 not found)
- Test: `domain/TargetValidatorTest.java`, `domain/DomainControllerTest.java`

**Interfaces:**
- Consumes: `Domain`, `User`, `UserRepository`.
- Produces: `record ResolvedTarget(String hostname, InetAddress address, int port)`; `TargetValidator.validate(String hostname, Integer port): ResolvedTarget` (throws `InvalidTargetException`; resolver injected as `Function<String, InetAddress[]>` bean, default `InetAddress::getAllByName`); `TargetValidator.normalizeHostname(String): String`; `DomainService.add(long userId, String hostname, Integer port): DomainView` (status `PENDING`, publishes `DomainAddedEvent(long domainId)` after commit); `DomainService.delete(long userId, long domainId)`; `DomainRepository`: `Optional<Domain> findByIdAndUserId(long id, long userId)`, `long countByUserId(long)`, `boolean existsByUserIdAndHostnameAndPort(long, String, int)`; `record DomainView(long id, String hostname, int port, String status, Long daysRemaining, Instant notAfter, String issuer, Instant checkedAt)`; `record PageResponse<T>(List<T> items, int page, int size, long total)`. `GET /api/domains` is added in Task 6.

- [ ] **Step 1: Write failing tests.** `TargetValidatorTest` (plain unit test, stub resolver): `normalizeHostname("Example.COM.")` = `"example.com"`; rejects (`InvalidTargetException`) `https://example.com/x`, `" example.com"`, `"1.2.3.4"`, `"[::1]"`, `"a..b"`, a 64-character label, a 254-character name, `"localhost"` resolving to `127.0.0.1`; rejects names resolving to `10.0.0.5`, `192.168.1.1`, `172.16.0.1`, `169.254.169.254`, `0.0.0.0`, `100.64.0.1`, `::1`, `fe80::1`, `::ffff:127.0.0.1`; rejects a name whose answers are `[93.184.216.34, 10.0.0.5]`; accepts `93.184.216.34` and returns that address; rejects ports `22`, `0`, `70000`; port defaults to 443. `DomainControllerTest` (`@SpringBootTest @AutoConfigureMockMvc @RecordApplicationEvents`, resolver stubbed to a public IP): `POST /api/domains` valid → 201 with status `PENDING` and exactly one `DomainAddedEvent`; same host different case → 409; port 22 → 422; 51st domain → 422; `DELETE` own → 204 and gone; `DELETE` another user's domain → 404 (second user inserted directly); unauthenticated → 401.
- [ ] **Step 2: Run** `./mvnw -q -Dtest='TargetValidatorTest,DomainControllerTest' test`. Expected: FAIL.
- [ ] **Step 3: Implement.** Hostname rule: lowercase, strip one trailing dot, then RFC 1123 labels (≤ 63) and total ≤ 253, at least one dot, not an IP literal. Public means none of: any-local, loopback, link-local, site-local, multicast, `100.64.0.0/10`, IPv6 unique-local `fc00::/7`, and IPv4-mapped forms of those (check after unwrapping); every resolved answer must be public. `DomainService.add` is `@Transactional`, validates, enforces cap and uniqueness (also maps `DataIntegrityViolationException` to `DuplicateDomainException`), saves, then `ApplicationEventPublisher.publishEvent`. Controller reads user id from `@AuthenticationPrincipal Jwt`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -am "feat: domain management with SSRF guard"`

---

### Task 4: Certificate fetcher, status rule, check service

**Files:**
- Create: `check/CheckStatus` (exists), `check/CertificateFetcher.java`, `check/CertificateInfo.java`, `check/CertificateFetchException.java`, `check/TlsCertificateFetcher.java`, `check/StatusRule.java`, `check/CheckService.java`; test support `support/TestCertificates.java`, `support/TlsTestServer.java`
- Test: `check/StatusRuleTest.java`, `check/TlsCertificateFetcherTest.java`, `check/CheckServiceTest.java`

**Interfaces:**
- Consumes: `ResolvedTarget`, `TargetValidator.validate(String, Integer): ResolvedTarget`, `CheckResultRepository`, `DomainRepository`, `Clock`.
- Produces: `interface CertificateFetcher { CertificateInfo fetch(ResolvedTarget target) throws CertificateFetchException; }`; `record CertificateInfo(Instant notAfter, String issuer, String subject)`; `StatusRule.daysRemaining(Instant notAfter, Clock clock): long` (floor of whole days; negative when expired); `StatusRule.statusFor(Instant notAfter, Clock clock): CheckStatus`; `CheckService.check(long domainId): Optional<CheckResult>` (empty if the domain no longer exists); `TlsCertificateFetcher(Duration timeout)`; test helpers `TestCertificates.selfSigned(String cn, Instant notBefore, Instant notAfter): KeyStore` (BouncyCastle) and `TlsTestServer` (SSLServerSocket on port 0, modes: serve cert / accept-and-hang).

- [ ] **Step 1: Write failing tests.** `StatusRuleTest` with a fixed clock: now+31 d → OK; now+30 d → EXPIRING (`daysRemaining` 30); now → EXPIRING (0); now−1 s → EXPIRED (−1). `TlsCertificateFetcherTest` (target built directly as `new ResolvedTarget("localhost", InetAddress.getLoopbackAddress(), server.port())`, which bypasses the guard on purpose): valid self-signed cert → returns matching `notAfter`, subject `CN=…`; expired cert → still returns the past `notAfter`; server that accepts but never handshakes → throws `CertificateFetchException` within 2 s with a 500 ms timeout; closed port → `CertificateFetchException`. `CheckServiceTest` (Mockito fetcher, real Postgres): fetch OK → saved row status OK/EXPIRING with issuer/subject; fetch throws → saved row `UNREACHABLE` with `errorMessage`; fetcher answer asserts `TransactionSynchronizationManager.isActualTransactionActive()` is false; domain deleted before save (fetcher answer deletes it) → returns empty, no exception, no rows.
- [ ] **Step 2: Run** `./mvnw -q -Dtest='StatusRuleTest,TlsCertificateFetcherTest,CheckServiceTest' test`. Expected: FAIL.
- [ ] **Step 3: Implement.** `TlsCertificateFetcher`: plain `Socket` connect to `target.address()` with timeout, wrap with an `SSLContext` using a trust-all manager (comment the reason), set `SSLParameters` SNI to `target.hostname()`, set socket `soTimeout`, `startHandshake()`, read `getSession().getPeerCertificates()[0]` as `X509Certificate`, close; wrap every `IOException` in `CertificateFetchException`. `CheckService.check`: load domain (no tx), build `ResolvedTarget` through `TargetValidator.validate` (a rejection is stored as UNREACHABLE with the message), fetch, then save through `TransactionTemplate`; the save step re-checks the domain still exists. Alert evaluation is wired in Task 6.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -am "feat: TLS certificate fetcher and check service"`

---

### Task 5: Check triggers (on add, batch runner, startup catch-up)

**Files:**
- Create: `check/CheckBatchRunner.java`, `check/CheckOnAddListener.java`, `check/StartupCatchUp.java`, `common/AsyncConfig.java`
- Test: `check/CheckBatchRunnerTest.java`, `check/CheckOnAddTest.java`

**Interfaces:**
- Consumes: `CheckService.check(long)`, `DomainAddedEvent`, `DomainRepository`.
- Produces: `CheckBatchRunner.checkAll(): void`; `CheckBatchRunner.checkStale(Duration maxAge): void` (domains with no result newer than `maxAge`); concurrency cap 10 on virtual threads, one failing domain never stops the rest; `@TransactionalEventListener(phase = AFTER_COMMIT) @Async` listener calls `CheckService.check`; `StartupCatchUp` on `ApplicationReadyEvent` calls `checkStale(Duration.ofHours(24))`, disabled when `app.check.catch-up-enabled=false`.

- [ ] **Step 1: Write failing tests.** `CheckBatchRunnerTest`: 30 domains with a fake fetcher that records max concurrent calls → max ≤ 10 and all 30 get a result; one domain whose fetch throws a `RuntimeException` → the other 29 still get results; `checkStale(24h)` checks only domains lacking a result newer than 24 h (seed results with `checkedAt` 1 h and 30 h ago). `CheckOnAddTest` (`@SpringBootTest`, fake `CertificateFetcher` bean): adding a domain through `DomainService.add` → Awaitility (≤ 5 s) finds a `CheckResult` row; if the add transaction rolls back (duplicate), no check runs.
- [ ] **Step 2: Run** `./mvnw -q -Dtest='CheckBatchRunnerTest,CheckOnAddTest' test`. Expected: FAIL.
- [ ] **Step 3: Implement** with `Executors.newVirtualThreadPerTaskExecutor()` and a `Semaphore(10)`; log failures per domain; add `@EnableAsync` in `AsyncConfig`; set `app.check.catch-up-enabled=false` in the test profile.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -am "feat: check on add, batch runner and startup catch-up"`

---

### Task 6: Dashboard query and the N+1 demonstration

**Files:**
- Create: `domain/DomainRow.java`, `domain/DashboardService.java`
- Modify: `domain/DomainController.java` (add `GET /api/domains?page=&size=`), `application.yml` test profile (`hibernate.generate_statistics=true`)
- Test: `domain/DashboardQueryTest.java`

**Interfaces:**
- Consumes: `DomainView`, `PageResponse`, `StatusRule`, `Clock`.
- Produces: `DashboardService.list(long userId, Pageable): PageResponse<DomainView>` (PENDING when no result; `daysRemaining` from `StatusRule`); `record DomainRow(long id, String hostname, int port, CheckStatus status, Instant notAfter, String issuer, Instant checkedAt)` as the JPQL constructor projection.

- [ ] **Step 1: Naive version and failing assertion.** First implement `list` naively (load the page of domains, then `findFirstByDomainIdOrderByCheckedAtDesc` per domain). Write `DashboardQueryTest`: seed 20 domains each with 3 results; call `list(userId, PageRequest.of(0, 20))`; read the prepared-statement count from `SessionFactory.getStatistics()` and assert it is ≤ 2 (one page query plus one count). Run it. Expected: FAIL showing about 22 statements. Commit this red state as `test: demonstrate N+1 on dashboard` (the interview artifact; the fix is a separate commit).
- [ ] **Step 2: Fix.** Replace with one JPQL query: `select new DomainRow(...) from Domain d left join CheckResult r on r.domain = d and r.id = (select max(r2.id) from CheckResult r2 where r2.domain = d) where d.user.id = :userId`, with a separate count query, mapped to `DomainView`.
- [ ] **Step 3: Also assert behavior:** PENDING for a domain with no result; correct `daysRemaining`; ordering by hostname; another user's domains never appear; `GET /api/domains` returns the `PageResponse` JSON for the authenticated admin.
- [ ] **Step 4: Run** `./mvnw -q -Dtest=DashboardQueryTest test`. Expected: PASS (≤ 2 statements).
- [ ] **Step 5: Commit** `git commit -am "perf: single-query dashboard, fixes N+1"`

---

### Task 7: Alerts

**Files:**
- Create: `alert/AlertSender.java`, `alert/AlertMessage.java`, `alert/AlertSendException.java`, `alert/SmtpAlertSender.java`, `alert/AlertEvaluator.java`
- Modify: `check/CheckService.java` (call `AlertEvaluator.evaluate` after a result is saved)
- Test: `alert/AlertEvaluatorTest.java`, `alert/SmtpAlertSenderTest.java`

**Interfaces:**
- Consumes: `CheckResult`, `AlertSentRepository`, `UserRepository`, `Clock`.
- Produces: `interface AlertSender { void send(AlertMessage message) throws AlertSendException; }`; `record AlertMessage(String to, String hostname, Instant notAfter, long daysRemaining, int thresholdDays)`; `AlertEvaluator.evaluate(long domainId, CheckResult result): void` (never throws; logs send failures); `AlertSentRepository.existsByDomainIdAndCertNotAfterAndThresholdDays(long, Instant, int)`.

- [ ] **Step 1: Write failing tests.** `AlertEvaluatorTest` (fake `AlertSender` recording messages, real Postgres): days 31 → no email; 30 → one email threshold 30, one row; then 14 on a later run → email threshold 14; first seen at 5 days → exactly one email (threshold 7) and rows for 30, 14, 7; same run repeated → no second email; certificate renewed (new `notAfter`) at 29 days → email again for 30; EXPIRED and UNREACHABLE results → no email; sender throws `AlertSendException` → no `alerts_sent` rows, evaluator does not throw, and a later run with a working sender sends. `SmtpAlertSenderTest`: Testcontainers `axllent/mailpit`; send one message; query Mailpit's HTTP API (`/api/v1/messages`) and assert recipient, a subject containing the hostname and the threshold; with the SMTP port closed → `AlertSendException`.
- [ ] **Step 2: Run** `./mvnw -q -Dtest='AlertEvaluatorTest,SmtpAlertSenderTest' test`. Expected: FAIL.
- [ ] **Step 3: Implement.** `AlertEvaluator`: skip unless status is OK or EXPIRING; crossed = thresholds {30, 14, 7} with `days <= t` and no existing row; if non-empty send one message for `min(crossed)`, then save one `AlertSent` row per crossed threshold in a short transaction; recipient is the owning user's email. `SmtpAlertSender` uses `JavaMailSender`; sender address from `app.alert.from`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `git commit -am "feat: expiry alerts with dedup"`

---

### Task 8: Daily scheduler and end-to-end flow

**Files:**
- Create: `check/DailyCheckJob.java`
- Test: `check/DailyCheckJobTest.java`, `EndToEndTest.java`

**Interfaces:**
- Consumes: `CheckBatchRunner.checkAll()`.
- Produces: `DailyCheckJob.run()` annotated `@Scheduled(cron = "${app.check.cron:0 0 6 * * *}", zone = "UTC")`; `@EnableScheduling` on the application.

- [ ] **Step 1: Write failing tests.** `DailyCheckJobTest`: `run()` invokes `checkAll()` once; the default cron resolves to `0 0 6 * * *` and zone UTC (read the annotation). `EndToEndTest` (`@SpringBootTest` with random port or MockMvc, fake fetcher returning a certificate expiring in 5 days, SMTP pointed at a Mailpit container): login → `POST /api/domains` → Awaitility until `GET /api/domains` shows status `EXPIRING` and `daysRemaining` 5 → Mailpit holds exactly one message mentioning the hostname → trigger `DailyCheckJob.run()` → still exactly one message (dedup).
- [ ] **Step 2: Run** `./mvnw -q -Dtest='DailyCheckJobTest,EndToEndTest' test`. Expected: FAIL.
- [ ] **Step 3: Implement** the job and `@EnableScheduling`.
- [ ] **Step 4: Run the whole backend suite** `./mvnw -q verify`. Expected: all tests PASS.
- [ ] **Step 5: Commit** `git commit -am "feat: daily scheduler and end-to-end test"`

---

### Task 9: Frontend scaffold, API client, authentication

**Files:**
- Create: `frontend/` (Vite react-ts template), `src/api/types.ts`, `src/api/client.ts`, `src/auth/AuthContext.tsx`, `src/pages/LoginPage.tsx`, `src/App.tsx` (router), `vite.config.ts` (dev proxy `/api` → `http://localhost:8080`; Vitest `jsdom`)
- Test: `src/auth/auth.test.tsx`, `src/api/client.test.ts`

**Interfaces:**
- Produces: `types.ts`: `type DomainStatus = 'PENDING'|'OK'|'EXPIRING'|'EXPIRED'|'UNREACHABLE'`; `interface DomainView { id:number; hostname:string; port:number; status:DomainStatus; daysRemaining:number|null; notAfter:string|null; issuer:string|null; checkedAt:string|null }`; `interface PageResponse<T> { items:T[]; page:number; size:number; total:number }`; `client.ts`: `apiClient.login(email, password): Promise<{token:string; expiresAt:string}>`, `apiClient.listDomains(page, size): Promise<PageResponse<DomainView>>`, `apiClient.addDomain(hostname, port?): Promise<DomainView>`, `apiClient.deleteDomain(id): Promise<void>`; `useAuth(): { token: string|null; login(email,password): Promise<void>; logout(): void }`; a 401 response clears the token and navigates to `/login`.

- [ ] **Step 1: Scaffold** with `npm create vite@latest frontend -- --template react-ts`; install `react-router-dom`, `@tanstack/react-query`, and dev deps `vitest`, `jsdom`, `@testing-library/react`, `@testing-library/user-event`, `@testing-library/jest-dom`. Set `"strict": true` (already default) and confirm `npx tsc --noEmit` passes.
- [ ] **Step 2: Write failing tests.** `client.test.ts` (mock `fetch`): attaches `Authorization: Bearer <token>`; on a 401 response clears the token. `auth.test.tsx`: submitting valid credentials stores the token (in memory and `sessionStorage`) and navigates to `/`; invalid credentials show an error message and stay on `/login`; unauthenticated visit to `/` redirects to `/login`.
- [ ] **Step 3: Run** `npx vitest run`. Expected: FAIL.
- [ ] **Step 4: Implement** `client.ts`, `AuthContext`, `LoginPage`, and route guard.
- [ ] **Step 5: Run** `npx vitest run && npx tsc --noEmit`. Expected: PASS, no type errors.
- [ ] **Step 6: Commit** `git add frontend && git commit -m "feat: frontend scaffold, API client and login"`

---

### Task 10: Dashboard UI

**Files:**
- Create: `src/components/StatusBadge.tsx`, `src/components/DomainTable.tsx`, `src/components/AddDomainForm.tsx`, `src/pages/DashboardPage.tsx`
- Test: `src/components/DomainTable.test.tsx`, `src/components/AddDomainForm.test.tsx`

**Interfaces:**
- Consumes: `apiClient`, `DomainView`, TanStack Query.
- Produces: `<StatusBadge status={DomainStatus} />`; `<DomainTable domains={DomainView[]} onDelete={(id:number)=>void} />`; `<AddDomainForm onSubmit={(hostname:string, port?:number)=>Promise<void>} />`; `DashboardPage` polls `listDomains` every 10 s while any domain is `PENDING`.

- [ ] **Step 1: Write failing tests.** `DomainTable`: renders one row per domain with hostname, days remaining and a badge labelled by status; `PENDING` rows show "Checking…" and no days; `EXPIRING` and `EXPIRED` badges differ in an accessible text label (not color alone); clicking delete calls `onDelete(id)`. `AddDomainForm`: submitting `"example.com"` calls `onSubmit("example.com", undefined)`; an empty hostname shows a validation message and does not submit; a rejected submit shows the server's problem `detail`.
- [ ] **Step 2: Run** `npx vitest run`. Expected: FAIL.
- [ ] **Step 3: Implement** the components and page (add and delete via mutations that invalidate the list query; logout button).
- [ ] **Step 4: Run** `npx vitest run && npx tsc --noEmit && npm run build`. Expected: all PASS.
- [ ] **Step 5: Commit** `git commit -am "feat: dashboard UI"`

---

### Task 11: Containers, full local stack, README

**Files:**
- Create: `backend/Dockerfile` (multi-stage: `eclipse-temurin:25-jdk` build, `eclipse-temurin:25-jre` run, container-aware heap flag), `frontend/Dockerfile` (node build, nginx serve), `frontend/nginx.conf` (serve SPA, proxy `/api` to `backend:8080`), `backend/src/main/resources/application-local.yml`, `README.md`
- Modify: `docker-compose.yml` (add `backend` and `frontend` services, healthchecks, env for admin credentials and a ≥ 32-byte dev JWT secret)

**Interfaces:**
- Consumes: everything above. Produces: `docker compose up --build` serving the UI at `http://localhost:3000`, Mailpit UI at `http://localhost:8025`.

- [ ] **Step 1: Build and start** `docker compose up --build -d`. Expected: all four services healthy (`docker compose ps`).
- [ ] **Step 2: Smoke test** with `curl`: `GET /actuator/health` returns `{"status":"UP"}`; login via `POST /api/auth/login` returns a token; add `example.com` with that token; within 10 s `GET /api/domains` shows a non-PENDING status.
- [ ] **Step 3: Browser check.** Open the UI, log in, add a domain, see the badge change from "Checking…" to a real status, delete it.
- [ ] **Step 4: Write `README.md`:** what it is, architecture sketch, how to run (compose and dev mode), the JPA decisions (child-side mapping, no collections, the N+1 story with the red/green commits), security notes (trust-all manager rationale, SSRF guard, token storage tradeoff), test strategy, and a "known limits / next steps" list pointing to the spec's post-MVP items.
- [ ] **Step 5: Commit** `git add -A && git commit -m "feat: containers, compose stack and README"`

---

### Task 12: GitHub Actions CI

**Files:**
- Create: `.github/workflows/ci.yml`

**Interfaces:**
- Consumes: `./mvnw verify` in `backend/`; `npm ci`, `npx tsc --noEmit`, `npm run lint`, `npx vitest run`, `npm run build` in `frontend/`.
- Produces: workflow `CI` with jobs `backend` and `frontend`, triggered on `push` and `pull_request`.

- [ ] **Step 1: Write the workflow.** `backend` job on `ubuntu-latest`: `actions/setup-java` (temurin, 25, Maven cache), `./mvnw -B verify` (Docker is available for Testcontainers). `frontend` job: `actions/setup-node` (Node 24, npm cache), the commands listed above.
- [ ] **Step 2: Validate locally** by running each job's commands once from a clean checkout directory. Expected: all PASS.
- [ ] **Step 3: Push check.** Once the user has created the GitHub repository and approved pushing, push and confirm both jobs go green; add the CI badge to `README.md`. Do not create the remote or push without explicit approval.
- [ ] **Step 4: Commit** `git add .github README.md && git commit -m "ci: GitHub Actions for backend and frontend"`

---

## Plan 1 done when

`./mvnw verify` and the frontend checks pass locally and in CI, `docker compose up --build` runs the full stack, the end-to-end test passes, and the README explains the design. Plan 2 (AWS) is written after this.
