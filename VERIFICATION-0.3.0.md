# Capability verification: qr-ivo 0.3.0-SNAPSHOT

First checked on 2026-12-22 at commit `dea25b4`. Real databases and the Spring Boot 4.2 app were added the
same day, at commit `7d429b0` plus the changes in the commit that adds them. Run on Windows 11 with Java 24
and Docker 29.10.1. Real Razorpay was never contacted: WireMock stood in for its API.

## 1. Build

| Build | Result | Tests (core / payments / razorpay / starter / sample) |
|---|---|---|
| `mvn clean verify` (Spring Boot 3.5.16) | Pass | 846 (272 / 205 / 72 / 259 / 38) |
| `mvn clean verify -Dspring-boot.version=4.2.0` | Pass | 846 (272 / 205 / 72 / 259 / 38) |
| `mvn clean verify -Pdb-it` (Spring Boot 3.5.16) | Pass | 846 + 37 on real databases (section 3) |
| `mvn clean verify -Pdb-it -Dspring-boot.version=4.2.0` | Pass | 846 + 37 on real databases (section 3) |
| `mvn clean install -DskipTests` | Pass | — |

The plain builds don't run the real-database tests: only `-Pdb-it` does, and it needs Docker.

## 2. As a user would use it, on Spring Boot 3.5.16

A new Spring Boot 3.5.16 app, in a temporary folder outside the repo, used the `0.3.0-SNAPSHOT` artifacts from
the local Maven repository. Its dependencies: `qr-ivo-spring-boot-starter`, `qr-ivo-payments`,
`qr-ivo-razorpay`, `spring-boot-starter-web`, `spring-boot-starter-jdbc`, H2 and the PostgreSQL driver.
It had an order listener with plain `@EventListener` methods, as in the README. The checks started the app
with different configs and called it over real HTTP, 5 test methods in all. Instead of waiting for
timeouts, they moved a `Clock` bean forward and ran the scheduler's jobs by hand. The app and its checks
were deleted afterwards.

| # | Capability | How tested | Result |
|---|---|---|---|
| a | 0.1.0-style config (`payee-vpa` + `payee-name` only) | `/qr-ivo/link`, `/qr-ivo/qr` (PNG) and `/qr-ivo/qr?format=svg` for 4 inputs (amount + note + ref, no amount, Tamil/Hindi note with `&#=`, ₹0.50), compared with the **published 0.2.0 core from Maven Central** in its own class loader | Pass: identical links, PNG bytes and SVG |
| b | Two payees, `?payee=` | `payees.a/b` + `default-payee: a`; no param gives `a`, `?payee=b` gives `b` (link and scanned QR) | Pass |
| b | Blank or unknown payee | `""`, `" "`, `zzz`, a UPI ID, `../a` on `/link` and `/qr` | Pass: `404` JSON, no configured UPI ID in the answer |
| b | `?pa=scammer@ybl` (also `pn`, `vpa`) | Link still pays payee `a`, no trace of the scammer ID | Pass |
| b | Bad amounts and sizes | `1E+999999999`, `100000000`, `99999999.999`, 30 digits, `-5`, `abc`, `size=5000` | Pass: `400` with `{"error":…}` and `Cache-Control: no-store` |
| c | Create → `PENDING` (JDBC store) | `PaymentService.create` + `RazorpayGateway.createQr` (WireMock); `/payments/{id}/status`; `/payments/{id}/qr` scans back to Razorpay's `image_content` | Pass |
| c | Signed `qr_code.credited` webhook → `PAID` | POST to `/qr-ivo/webhooks/razorpay`, HMAC-SHA256 with the webhook secret | Pass: `200 RECORDED`, `PAID`, source `GATEWAY_WEBHOOK`, listener ran once |
| c | Same webhook again | Second identical POST | Pass: still one event |
| c | Wrong signature | Body signed with another secret | Pass: `400`, request unchanged, no event |
| c | Wrong amount | ₹500 paid for ₹499 | Pass: `NEEDS_REVIEW`, review event once, no paid event |
| c | Expiry job | Clock +36 min, `expireAndRedeliver()` (run after the restart) | Pass: `EXPIRED`, expired event once, `/qr` gives `410`, the `PAID` request stays `PAID` |
| d | Restart keeps data | App stopped and started on the same database without creating tables | Pass: `PAID` and `PENDING` requests unchanged, the pending QR still served, no events replayed |
| e | Listener that throws once | Listener throws for one order, then clock +61 s and `expireAndRedeliver()` | Pass: stays `PAID` and unnotified after the failure; second call succeeds; no third call |
| f | Statement reconciliation | CSV with a match, a wrong amount and a salary line; `reconcile` then `apply`, then admin `confirm` | Pass: report changed nothing; apply made the wrong amount `NEEDS_REVIEW` and left the match `PENDING`; confirm made it `PAID` (`BANK_STATEMENT`, one event); applying again changed nothing |
| g | Razorpay off: direct links on | 0.1.0-style app: `/link` and `/qr` give `200`, no `PaymentService` bean | Pass |
| g | Razorpay on: direct links off | Payments app: `/link` and `/qr` give `404`, payment endpoints and webhook work | Pass |
| h | Missing Razorpay key secret | Packaged app jar with `java -jar`, webhook secret set | Pass: exit 1, `qr-ivo.razorpay.key-secret: must be set …` |
| h | Bad payee UPI ID | `--qr-ivo.payee-vpa=shop@` | Pass: exit 1, `qr-ivo.payee-vpa: Invalid UPI ID 'shop@': expected format name@bank` |
| h | Expiry not longer than close-by | `expiry=30m`, `close-by=30m` | Pass: exit 1, `qr-ivo.payments.expiry (PT30M) must be longer than qr-ivo.razorpay.close-by (PT30M) …` |
| h | No secrets printed | The three runs above used distinctive fake secrets; their whole output was searched | Pass: never printed |

## 3. Real databases

| Capability | How tested | Result |
|---|---|---|
| Payments flow c, d, e, f on PostgreSQL | The checks from section 2 on `postgres:17-alpine` through Testcontainers 2.0.5, tables from the starter's `qr-ivo/schema-postgresql.sql` | Pass |
| `JdbcPaymentStore` contract on PostgreSQL | `JdbcPaymentStoreRealDatabaseIT` (`-Pdb-it`): the 17 tests of `PaymentStoreContract`, including concurrent compare-and-set, plus a server check, on `postgres:17-alpine`. Each test gets a new database with `schema-postgresql.sql` | Pass: 18 tests, on Boot 3.5.16 and 4.2.0 |
| `JdbcPaymentStore` contract on MySQL | Same on `mysql:8.4` with `schema-mysql.sql`, plus a check that references are case-sensitive and notes keep Tamil, Hindi and emoji (`utf8mb4_bin`) | Pass: 19 tests, on Boot 3.5.16 and 4.2.0 |

## 4. As a user would use it, on Spring Boot 4.2.0

A second new app, with the `spring-boot-starter-parent` 4.2.0 and `spring-boot-starter-webmvc`. It used the
installed qr-ivo jars, built against Boot 3.5 as they will be published. The checks are the same as in
section 2, and each start first confirmed that Boot 4.2.0 was running.

| # | Capability | How tested | Result |
|---|---|---|---|
| a | 0.1.0-style config | Same 4 inputs, compared with the published 0.2.0 core | Pass: identical links, PNG bytes and SVG |
| b | Two payees, blank/unknown payee, `?pa=scammer`, bad amounts and sizes | Same as section 2 | Pass |
| c | Create → `PENDING` → signed webhook → `PAID` with one event; same webhook again; wrong signature; wrong amount; restart; expiry job | Same as section 2, on an H2 file database **and** on `postgres:17-alpine` | Pass on both |
| g | Direct links on without Razorpay, off with it | Same as section 2 | Pass |

The app and its checks were deleted afterwards.

## Not verified yet

| What | Needs |
|---|---|
| Razorpay's real API: create, fetch and close accept what qr-ivo sends and return what it expects (`image_content`, `close_by`, `notes`) | Your test keys: run `razorpay-check` (README, "Check your Razorpay test keys") |
| A real `qr_code.credited` webhook from Razorpay, with its real body and signature | Razorpay test or live mode, a tunnel (zrok) and the webhook set up in the dashboard |
| A real ₹1 payment marking an order `PAID`, and the polling fallback when the webhook is missed | Live mode, with QR Codes activated by Razorpay (Phase 16, layer 3) |
| Statement reconciliation on a real bank export | An anonymised real bank statement |
| `-Pdb-it` skipping its tests when Docker isn't running | A machine without Docker. It wasn't simulated: Testcontainers found Docker Desktop even with `DOCKER_HOST` pointing elsewhere, and stopping Docker would have stopped other containers. The skip is one `assumeTrue(isDockerAvailable())` before any container starts |
| The scheduler's own timing (every minute) | The checks ran the jobs by hand; only the starter's tests cover the timing |
| MySQL in a running app | The store passed its contract on MySQL 8.4, but the app-level flow (sections 2 and 4) ran on H2 and PostgreSQL only |
