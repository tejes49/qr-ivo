# PLAN-0.2-0.3.md — qr-ivo next versions

> Plan for Claude Code. Read `CLAUDE.md` first (all its coding rules still apply), then this file.
> Build **one phase at a time**. Finish a phase, make its tests pass, show me the result, and **don't commit until I say**.
> Never add `Co-Authored-By` or any Claude/Anthropic trailer to commit messages.

---

## 1. Goal

qr-ivo 0.1.0 makes UPI links and QR codes. These versions fix five known weaknesses so qr-ivo can run checkout in a real e-commerce site (BuildKart):

| # | Weakness in 0.1.0 | Fixed in | How |
|---|---|---|---|
| 1 | Can't confirm payments | 0.3.0 | Payment lifecycle + confirmation from a trusted source: Razorpay webhooks, bank statement reconciliation, or manual admin confirm |
| 2 | No merchant / signed QR | 0.2.0 + 0.3.0 | Full merchant params + a pluggable signer (0.2.0); Razorpay merchant QR codes (0.3.0) |
| 3 | One shop per app | 0.2.0 | Many payees (platform, sellers, technicians), looked up by id |
| 4 | Limits are guesses | 0.2.0 | Every limit configurable, 3 limit profiles, format checks only where the spec is clear |
| 8 | Easy to copy | 0.3.0 | The payment lifecycle, gateway adapter and reconciliation are the hard parts nobody else ships |

### Two releases, not one
- **0.2.0** = phases 8–11 (weaknesses 2-partly, 3, 4). Small, safe, no new modules.
- **0.3.0** = phases 12–17 (weaknesses 1, 2, 8). New modules, Razorpay, database.

Shipping in two steps keeps each release testable and stays far below Maven Central's monthly release limits.

### Honest limits that stay (write these in the README)
- qr-ivo still can't **see** bank transfers by itself. Confirmation always comes from a trusted source: a gateway webhook, a bank statement, or a human.
- A valid NPCI `sign` needs a key registered with NPCI through your PSP or bank. qr-ivo can **attach** a signature using your key; it can't create a trusted key.
- NPCI's public linking spec doesn't give clear max lengths for most text fields, so limits stay configurable defaults, not "official" numbers.
- Money paid through Razorpay lands in the **platform's** Razorpay account. Paying sellers out (Razorpay Route etc.) is out of scope.

---

## 2. Module layout after 0.3.0

```
qr-ivo/
├── qr-ivo-core/                 (0.1.0, extended in 0.2.0)  plain Java, depends only on zxing:core
├── qr-ivo-payments/             (NEW in 0.3.0)  plain Java, depends on qr-ivo-core only
├── qr-ivo-razorpay/             (NEW in 0.3.0)  plain Java, depends on qr-ivo-payments + Gson
├── qr-ivo-spring-boot-starter/  wires everything; all new deps optional
└── qr-ivo-sample/               demo (never published)
```

Dependency rules:
- `qr-ivo-core` stays zxing-only. Never add Spring, Jackson, Gson or a DB driver there.
- `qr-ivo-payments`: **no** HTTP client, **no** JSON library, **no** Spring.
- `qr-ivo-razorpay`: uses `java.net.http.HttpClient` (JDK) + **Gson** for JSON. No Razorpay SDK. No Jackson (Spring Boot 3 vs 4 use different Jackson versions).
- Starter: `spring-jdbc`, `qr-ivo-payments` and `qr-ivo-razorpay` are **optional** dependencies. A 0.1.0-style app that only wants QR codes must not pull any of them.

**Backwards compatibility:** every 0.1.0 property, class and method keeps working in 0.2.0 and 0.3.0. Old properties become deprecated aliases (with metadata `deprecation` entries), never removed in 0.x.

### CLAUDE.md must be updated first (part of Phase 8)

CLAUDE.md section 2 "What qr-ivo does NOT do" says: no talking to a gateway, no confirming payments, no network calls, no database. This plan changes that on purpose. In Phase 8, rewrite that section so it says:

- **`qr-ivo-core`** keeps every 0.1.0 non-goal: offline, no network, no database, no Spring.
- **`qr-ivo-payments`** tracks payment status but makes no network calls and holds no driver.
- **`qr-ivo-razorpay`** is the only module that makes network calls, and only to Razorpay.
- **The starter** may use a database through optional `spring-jdbc`, only when `qr-ivo.payments.store=jdbc`.
- Still forbidden everywhere: moving money, storing card or bank details, accepting a payee UPI ID from a request, and marking a payment paid without a verified source.

Also update section 4 (project structure), section 11 (roadmap, point to this file) and add one line at the top of CLAUDE.md: *"For 0.2.0 and later, also read PLAN-0.2-0.3.md."*

### Fit the existing 0.1.0 code (don't redesign it)

These public types already exist on Maven Central and must keep working:

| Existing type | Rule for 0.2.0 |
|---|---|
| `UpiPayment` record (6 components: `payeeVpa, payeeName, amount, note, transactionRef, merchantCode`) | Add the new components **after** the 6 old ones, and keep a **public 6-argument constructor** that delegates with `null`s, so `new UpiPayment(a, b, c, d, e, f)` still compiles and runs. Builder methods only grow. Note in the CHANGELOG that record deconstruction patterns (`case UpiPayment(var a, ...)`) need the new arity. |
| `UpiValidator.Limits(maxAmount, noteMaxLength)` record, `defaults()`, `withMaxAmount`, `withNoteMaxLength` | **Extend this record**, don't create a new `UpiLimits` class. Add new components after the two old ones; keep a public 2-argument constructor, `defaults()` and both withers. Add `strict()`, `lenient()` and new withers. |
| Public constants `MAX_NAME_LENGTH`, `DEFAULT_NOTE_MAX_LENGTH`, `MAX_REF_LENGTH`, `MAX_AMOUNT_DECIMALS`, `ABSOLUTE_MAX_AMOUNT`, `VPA_PATTERN` | Keep them with the same values (they're the STRICT defaults). Don't delete or rename them. |
| `UpiValidator.payeeVpaErrors`, `payeeNameErrors`, `merchantCodeErrors` | Keep them; add matching methods for new fields. |
| `UpiLinkBuilder.build(UpiPayment)` | Same output for 0.1.0-style payments, byte for byte. New overload `build(UpiPayment, UpiLinkSigner)`. |
| `QrIvo(QrIvoProperties)` constructor and all its methods | Keep them; they act on the default payee. Add `forPayee(id)`. |
| `QrIvoProperties` top-level `max-amount` and `note-max-length` | Keep them working as deprecated aliases of `qr-ivo.limits.*`. |
| `QrIvoController.MAX_AMOUNT_TEXT_LENGTH = 20` | Keep it; move the value into core if both need it, same number. |

Before starting Phase 8, run `mvn clean verify` on the current `main` and note the test count (it should be 206). It must never go down.

---

# Version 0.2.0

## Phase 8: Merchant params + configurable limits (fixes #4, part of #2)

### New link params in `UpiPayment`
| Param | Field | Rule |
|---|---|---|
| `tid` | `transactionId` | optional, letters/digits/`-`/`_`, max 35 (configurable) |
| `url` | `referenceUrl` | optional, must be `https://`, max 256 (configurable) |
| `mam` | `minimumAmount` | optional, same amount rules as `am`; must be ≤ `am` when both set |
| `mode` | `mode` | optional, exactly 2 digits (e.g. `01` static QR, `02` secure QR, `04` intent, `05` secure intent) |
| `purpose` | `purpose` | optional, exactly 2 digits |
| `orgid` | `orgId` | optional, exactly 6 digits |
| `mid`, `msid`, `mtid` | `merchantId`, `storeId`, `terminalId` | optional, letters/digits, max 20 (configurable) |
| `sign` | added by the signer only (Phase 9) | never set by hand |

- Link param order: `pa, pn, mc, tid, tr, tn, am, mam, cu, url, mode, purpose, orgid, mid, msid, mtid, sign`. Skip empty ones. Update the order test.
- `sign` is always last, so the signed part is everything before `&sign=`.
- Rule: if any of `mode`, `orgid`, `mid`, `msid`, `mtid` is set, `tr` is required (merchant links need a reference).

### Limits
- Extend the existing `UpiValidator.Limits` record (see "Fit the existing 0.1.0 code"). Every limit has a default and can be changed: payee name, note, ref, tid, url, merchant ids, max amount. The old public constants stay as the STRICT values.
- Three profiles: `STRICT` (current 0.1.0 values), `DEFAULT` (same as STRICT for now), `LENIENT` (note 80, name 99, ref 35, no extra rules beyond the spec formats).
- The absolute cap `ABSOLUTE_MAX_AMOUNT = 99999999.99` and the 20-char amount-text cap **can't** be turned off by any profile (DoS protection).
- Spring config:
  ```yaml
  qr-ivo:
    limits:
      profile: default        # strict | default | lenient
      note-max-length: 50     # overrides the profile
      max-amount: 100000.00
  ```
  `qr-ivo.note-max-length` and `qr-ivo.max-amount` from 0.1.0 still work (deprecated aliases).

### Tests
- Each new param: valid value, each invalid shape, correct encoding, correct position in the link.
- `mam` > `am` → error. Merchant params without `tr` → error.
- Each profile; override beats profile; old 0.1.0 properties still work.
- The 0.1.0 link-builder tests still pass unchanged (same output for the same input).
- Scan-back test for a link with every param set.
- ✅ **Done when:** all tests pass and a 0.1.0 config produces byte-identical links.

## Phase 9: Link signer SPI (part of #2)

- `UpiLinkSigner` interface in core: `String sign(String unsignedLink)` → Base64 signature.
- `RsaUpiLinkSigner`: `SHA256withRSA` over the UTF-8 bytes of the full link **without** `&sign=...`, Base64 output. Constructed from a `PrivateKey` (or PEM/PKCS#8 file in the starter).
- `UpiLinkBuilder.build(payment, signer)` appends `&sign=<url-encoded Base64>` as the last param.
- Spring: if a `UpiLinkSigner` bean exists, or `qr-ivo.signing.private-key-location` is set, links are signed. Otherwise unsigned (0.1.0 behaviour).
- Javadoc + README must say clearly: *"Signing only helps if this key is registered with NPCI through your PSP or bank. qr-ivo does not issue keys."*
- Never log the key or its path contents. Fail at startup if the key file is unreadable.
- Tests: generate an RSA key pair in the test; sign; verify with the public key; changing one character of the link fails verification; `sign` is always the last param; scan-back of a signed link.
- ✅ **Done when:** signed links verify with the matching public key.

## Phase 10: Multiple payees (fixes #3)

- `Payee` record: `id`, `vpa`, `name`, optional `merchantCode`, `orgId`, `merchantId`, `storeId`, `terminalId`. Validated with the same rules as `UpiPayment`.
- `PayeeRegistry` SPI: `Optional<Payee> find(String id)`.
- Built-in `ConfigPayeeRegistry` from config:
  ```yaml
  qr-ivo:
    default-payee: buildkart
    payees:
      buildkart:
        vpa: ${BUILDKART_VPA}
        name: BuildKart
        merchant-code: "5211"
      painter-ravi:
        vpa: ${RAVI_VPA}
        name: Ravi Painting Works
  ```
- An app can replace it with its own `PayeeRegistry` bean (e.g. sellers loaded from its database). `@ConditionalOnMissingBean`.
- 0.1.0 `qr-ivo.payee-vpa` / `payee-name` still work: they become a payee with id `default`.
- `QrIvo` API: `qrIvo.forPayee("painter-ravi").link(amount, note)`, same for `qrPng`, `qrSvg`, `payment()`. Unknown id → `QrIvoException("Unknown payee 'x'")`.
- Endpoints: new optional `payee` query param holding an **id only**. Unknown id → `404` JSON. The endpoint must still never accept a raw UPI ID (`pa`, `vpa`, `payeeVpa`...). Optional `qr-ivo.web.allowed-payees` list; if set, other ids → `404`.
- Startup validation: every configured payee is checked; errors name the property (`qr-ivo.payees.painter-ravi.vpa: ...`).
- Tests: config registry; custom registry bean wins; default payee; unknown id (API and HTTP); raw-VPA params still ignored; allowed-payees; 0.1.0 config still works.
- ✅ **Done when:** two payees produce two different correct links from the same app.

## Phase 11: Release 0.2.0

- README: new params table, limit profiles, signer (with the honest note), multiple payees, an upgrade note from 0.1.0.
- CHANGELOG.md (new): 0.1.0 and 0.2.0 entries.
- Real-phone test: a ₹1 payment to two different payees from the sample app.
- Then the usual release steps from Phase 7 of CLAUDE.md (dry run, deploy, Publish on the portal, tag, bump to `0.3.0-SNAPSHOT`).
- ✅ **Done when:** 0.2.0 is on Maven Central and a fresh project can use `forPayee(...)`.

---

# Version 0.3.0

## Phase 12: Payment lifecycle module `qr-ivo-payments` (fixes #1, #8)

### Model
- `PaymentRequest` (record): `id` (random, unguessable), `orderId` (from the app), `payeeId`, `amount` (BigDecimal), `currency` (INR), `reference` (the `tr` sent in the link), `status`, `createdAt`, `expiresAt`, `paidAt`, `confirmation` (source + external id, e.g. Razorpay payment id), `version` (for optimistic locking).
- `PaymentStatus`: `PENDING`, `PAID`, `EXPIRED`, `CANCELLED`, `NEEDS_REVIEW`.
  - Allowed: `PENDING → PAID | EXPIRED | CANCELLED | NEEDS_REVIEW`, `NEEDS_REVIEW → PAID | CANCELLED`, `EXPIRED → NEEDS_REVIEW` (late payment found).
  - `PAID` and `CANCELLED` are final. Any other transition throws.
- `NEEDS_REVIEW` = something is off (amount mismatch, late payment, duplicate). Never auto-marked `PAID`.

### Services
- `ReferenceGenerator`: `SecureRandom`, Crockford Base32, configurable prefix (`BK`), total ≤ 35 chars, only letters/digits. Default length gives ≥ 100 bits of randomness.
- `PaymentStore` SPI: `save`, `findById`, `findByReference`, `findByOrderId`, `findPendingExpiredBefore(Instant)`, and `transition(id, expectedStatus, newStatus, ...)` that succeeds **only** if the stored status still equals `expectedStatus` (compare-and-set). This is what stops double processing.
- `InMemoryPaymentStore`: for tests and demos. Logs a WARN at startup: "not for production".
- `PaymentService`:
  - `create(orderId, amount, payeeId)` → `PaymentRequest` + its link. Amount comes from the **app's server-side order**, never from a browser request.
  - One `PENDING` request per `orderId` at a time; creating again returns the existing one if it hasn't expired.
  - `markPaid(reference, paidAmount, source, externalId)`: amount must equal exactly (BigDecimal `compareTo`), else `NEEDS_REVIEW`. Already `PAID` with the same `externalId` → no-op (idempotent). Different `externalId` on a paid request → `NEEDS_REVIEW` (possible double payment).
  - `confirmManually(id, adminNote)` and `cancel(id)`.
  - `expireOverdue(now)`.
  - Uses a `Clock` (injectable) for all times, so tests control time.
- `PaymentListener` SPI: `onPaid`, `onExpired`, `onNeedsReview`, called only after a successful transition.

### Tests
- Every allowed and forbidden transition. Expiry with a fake `Clock`.
- Amount mismatch → `NEEDS_REVIEW`. Duplicate webhook → one `onPaid` call.
- 50 threads calling `markPaid` on the same reference → exactly one succeeds.
- Reference: format, length, uniqueness over 100,000 generated.
- ✅ **Done when:** the state machine can't be pushed into an invalid state by any test.

## Phase 13: Reconciliation + manual confirmation (fixes #1 without a gateway)

For shops that get money straight to their UPI ID (no gateway):

- `StatementReconciler`: reads a bank-statement CSV with a configurable column mapping (date, narration/description, credit amount; date format; skip header rows).
- For each credit line, it looks for a known `reference` inside the narration text, then checks the amount.
- Result per line: `MATCHED` (reference + exact amount + not expired), `LATE` (matched, but after expiry), `AMOUNT_MISMATCH`, `AMBIGUOUS` (several references found), `UNMATCHED`.
- Only `MATCHED` lines may confirm automatically, and only if `autoConfirm=true`. Default is **false**: the app shows the matches to an admin, who confirms them.
- `LATE` and `AMOUNT_MISMATCH` → `NEEDS_REVIEW`.
- No endpoint for upload. The app calls `reconciler.reconcile(inputStream, mapping)` behind its own admin security.
- README must say: bank narration formats differ, and some banks cut the note, so always check a real statement of your bank first.
- Tests: sample statements in 2–3 different column layouts; each result type; a reference split by the bank's line wrap is **not** matched (no guessing).
- ✅ **Done when:** a sample statement gives the expected result for every line.

## Phase 14: Razorpay module `qr-ivo-razorpay` (fixes #1 and #2)

Uses Razorpay's QR Codes API. Each payment gets a **single-use, fixed-amount** QR from Razorpay's merchant account, so apps see a merchant QR, and Razorpay tells us when it's paid.

### Client (JDK `HttpClient` + Gson, Basic auth with key id + key secret)
- `createQr(PaymentRequest)` → `POST https://api.razorpay.com/v1/payments/qr_codes` with `type=upi_qr`, `usage=single_use`, `fixed_amount=true`, `payment_amount` **in paise**, `description`, `close_by`, `notes` (`qr_ivo_reference`, `order_id`).
  - **Paise conversion:** `amount.movePointRight(2).intValueExact()`. ₹499.00 → 49900. Test it; a mistake here charges 100× too little or too much.
  - `close_by`: Unix seconds. Default 30 min, max 2 h (Razorpay recommends ≤ 2 h for single-use). Config value above 2 h → startup error.
  - Save the Razorpay QR id on the `PaymentRequest`.
  - If the response has an `image_content` UPI link, render it with qr-ivo's own `UpiQrGenerator`. Otherwise use Razorpay's `image_url`.
- `closeQr(qrId)` when a request expires or is cancelled.
- `fetchPayments(qrId)` for the polling fallback.
- Timeouts (connect 5 s, read 10 s). Retry only idempotent GETs. Never log key secret or Authorization header. Error responses → `RazorpayException` with Razorpay's error code and description.

### Webhook verifier
- Verify **before parsing**: HMAC-SHA256 of the **raw request body bytes**, key = webhook secret, hex output, compared to the `X-Razorpay-Signature` header with `MessageDigest.isEqual` (constant time).
- Missing header, wrong signature, or no webhook secret configured → reject.
- Webhook secret ≠ API key secret. Test and live mode have different secrets.
- Handle `qr_code.credited`: read the QR id, payment id, amount (paise → rupees), and `notes.qr_ivo_reference` → `PaymentService.markPaid(...)`.
- Unknown events → accept and ignore (200).
- Idempotent: Razorpay retries webhooks, so the same event twice must not double-process (Phase 12 handles it).

### Tests
- WireMock (test scope) for every Razorpay call: success, 4xx, 5xx, timeout.
- Paise conversion: 1.00, 499, 10.50, 99999999.99.
- Signature: real HMAC example; one changed byte in the body → rejected; re-serialized JSON (spaces changed) → rejected, proving we use raw bytes.
- A recorded `qr_code.credited` sample payload (from Razorpay's docs) → `PAID`.
- ✅ **Done when:** the full flow works against WireMock: create → webhook → `PAID`.

## Phase 15: Starter wiring for payments

### Config
```yaml
qr-ivo:
  payments:
    enabled: true
    store: jdbc                 # memory | jdbc
    expiry: 35m                 # must be longer than razorpay.close-by
    reference-prefix: BK
  razorpay:
    enabled: true
    key-id: ${RAZORPAY_KEY_ID}
    key-secret: ${RAZORPAY_KEY_SECRET}
    webhook-secret: ${RAZORPAY_WEBHOOK_SECRET}
    close-by: 30m               # 3m to 2h
    poll-interval: 2m           # fallback if a webhook is missed
```
- Secrets only from environment variables or a secret store. A test checks no committed `.yml` contains a real-looking key.
- `razorpay.enabled=true` with any secret missing → startup fails, naming the property (never printing a secret).
- **Expiry rule:** with Razorpay enabled, `qr-ivo.payments.expiry` must be longer than `qr-ivo.razorpay.close-by`. Otherwise startup fails, naming both properties and their values. A customer can pay in the QR's last second, and the webhook arrives a little later; the request must still be `PENDING` then. The defaults (35 and 30 minutes) leave 5 minutes. `PaymentService`'s own default is 30 minutes, so the starter must always pass its value.

### Beans
- `PaymentService`, `ReferenceGenerator`, `PaymentStore` (memory or JDBC), `RazorpayGateway` (only if enabled), `StatementReconciler`.
- `JdbcPaymentStore` (optional `spring-jdbc`): table `qr_ivo_payment` with a unique index on `reference` and on `(order_id)` where status is PENDING (or check it in code if the DB can't), plus a `version` column. Besides the basic `PaymentRequest` fields it needs:
  - `note` (nullable, up to 500 chars): the app's full note, not the shortened one in the link.
  - `notified_at` (nullable).
  - The pending notification, all null when nothing is pending: `pending_events` (e.g. `PAID,NEEDS_REVIEW`), `notify_attempts`, `next_notify_at`. Index `next_notify_at` for `findNotificationsDue(now)`. `next_notify_at` is also null after the last attempt, while `pending_events` stays set.
  - The gateway's QR code (`GatewayQr`), all null when there is none: `gateway_qr_id` (up to 100 chars), `gateway_qr_content` (the `upi://` link, up to 2000 chars), `gateway_qr_image_url` (up to 2000 chars), `gateway_qr_closes_at` (Razorpay's `close_by`). When there is one, the id, the closing time and at least one of content and image URL are set.
  - Reviews go in a second table, `qr_ivo_payment_review`: `payment_id` (foreign key), `position` (keeps them oldest first), `reason`, `source`, `external_id`, `paid_amount`, `recorded_at`. Primary key (`payment_id`, `position`).
  - Ship `schema-h2.sql`, `schema-postgresql.sql`, `schema-mysql.sql`. Don't auto-run them; document how (Flyway/Liquibase or `spring.sql.init`).
- `transition(...)` = one `UPDATE ... WHERE id = ? AND status = ? AND version = ?`; 0 rows updated = someone else won. New review rows are inserted in the **same transaction**, and only if that `UPDATE` changed a row.
- Spring events published after commit: `QrIvoPaymentPaidEvent`, `QrIvoPaymentExpiredEvent`, `QrIvoPaymentNeedsReviewEvent`. The app's plain `@EventListener` marks its order as paid.
  - **Warning:** `@TransactionalEventListener` and `@Async` listeners hide failures from qr-ivo, so a failed order update would **not** be retried. Put this warning in the README too, in the same phase that adds the events.
- Scheduler (only when payments are enabled): expire overdue requests (and close their Razorpay QR); call `paymentService.redeliverPending(now)` every minute, so listeners that failed or were missed in a crash are called again; poll Razorpay for `PENDING` gateway requests every `poll-interval`.

### Endpoints
| Method + path | What | Notes |
|---|---|---|
| `GET {base}/payments/{id}/qr` | QR image for an existing request | `404` if unknown, `410` if expired/cancelled. With Razorpay enabled, see the rule below |
| `GET {base}/payments/{id}/status` | `{"status":"PENDING"}` | Nothing else: no amount, no payee, no order id |
| `POST {base}/webhooks/razorpay` | Razorpay webhook | Reads the **raw body**; responds fast (< 5 s); `400` on bad signature |

- **With Razorpay enabled, show only the Razorpay QR.** The link from `PaymentService.create` pays the UPI ID directly, so Razorpay never sees that payment and no webhook comes. The `/qr` endpoint, the sample and the README must never show that link or a QR made from it.
  - `gateway_qr_content` is set → draw the QR from it. Only the image URL is set → redirect (`302`) to it.
  - No Razorpay QR yet (e.g. the API call failed) → `503` with the usual error JSON. Never fall back to the direct link.
  - The Razorpay QR has closed but the request is still `PENDING` (the 5 minutes above) → `410`.
- **No endpoint creates payments.** The app calls `paymentService.create(orderId, amount, payeeId)` in its own checkout code, using the price from its own database.
- **No endpoint confirms payments manually.** The app calls `confirmManually` behind its own admin login.
- `{id}` is the random id, never the order id or the reference.
- Same headers and error format as 0.1.0. The exception handler stays local to qr-ivo's controllers.

### Tests
- Memory and JDBC (H2) stores pass the **same** contract test suite, including `note`, `notifiedAt`, the pending notification, the gateway QR (content only, image URL only, both, none) and several reviews surviving a round trip.
- A listener that throws once is called again by the scheduler, and `notified_at` is then set in the database.
- Startup failures for missing secrets, and for an expiry equal to or shorter than `close-by`. Without Razorpay, a short expiry is fine.
- With Razorpay enabled, `/qr` gives the Razorpay QR (scan it back and compare with `gateway_qr_content`), redirects when there is only an image URL, and gives `503` without a Razorpay QR, never the direct link.
- Webhook endpoint with a real HMAC; a bad signature → 400, nothing changes.
- Events fire at least once, after commit; listeners must be idempotent.
- Expiry job closes the Razorpay QR (WireMock).
- Everything still runs on Spring Boot 3.5 and 4.2.
- ✅ **Done when:** a test app goes create → QR → webhook → `PAID` event, using H2 and WireMock.

## Phase 16: Sample checkout + real test

- `qr-ivo-sample` gets a "BuildKart demo checkout": a fake cart (e.g. 2 bags of cement), a Pay button, a QR page that polls `/status` every 3 s and shows "Paid ✓".
- Testing has three layers, because **a test-mode QR can't be scanned**: Razorpay says only Live Mode QR codes can be ([QR Codes FAQ](https://razorpay.com/docs/payments/qr-codes/faqs)).

**Layer 1: simulated webhook** (no Razorpay account or tunnel needed)
- A dev-only helper in `qr-ivo-sample` sends a correctly signed `qr_code.credited` request to the local app's `/webhooks/razorpay`, over real HTTP. It signs the raw body with the **test** webhook secret from the environment and puts the request's reference in the QR's `notes`, as Razorpay does. It needs no Razorpay QR, so fake API keys are enough.
- **Never enabled by default, never in a production profile.** It exists only with the Spring profile `dev` **and** its own property set to `true`. The app refuses to start if it's on together with a `prod`/`production` profile or a `rzp_live_` key. It only ever calls `localhost`, and it's never in a published module.
- Check: right amount → `PAID` and the page shows "Paid ✓"; the same webhook twice → paid once; wrong amount → needs review; wrong signature → `400`, nothing changes.

**Layer 2: Razorpay test mode** (real API, no money)
1. Set the test keys (`rzp_test_...`) as environment variables. QR Codes may have to be activated by Razorpay support first, and so may the `image_content` field.
2. Create, fetch and close a QR through the API. Check the fields against what our client expects, above all `image_content`, `close_by` and `notes`. The sample does this: `java -jar qr-ivo-sample-....jar razorpay-check` (README, "Check your Razorpay test keys"). Only the account owner runs it, with their own keys.
3. Try a test payment. Razorpay documents no test route or dashboard button for QR Codes. The closest is the [BharatQR test route](https://razorpay.com/docs/payments/payment-methods/bharatqr/testing): `POST /v1/bharatqr/pay/test` with `reference` (a `qr_...` id), `amount` in paise and `method: upi`. It's documented for BharatQR codes only, so it may not accept ours. Call it only with the sample's `razorpay-check --try-test-payment`, never from the library. (Docs checked again on 2026-12-16: still no test route for QR Codes.)
   - It works → check that `qr_code.credited` arrives through the tunnel and the order turns `PAID`. Save the body, without personal data, as a test fixture.
   - It doesn't → write that down here and rely on layers 1 and 3.

**Layer 3: ₹1 in live mode** (only after the account **and** QR Codes are activated)
1. Set live keys and a separate live webhook secret as environment variables, with the layer 1 helper off. Add the webhook URL in the dashboard's live mode.
2. Pay a ₹1 order by scanning the Razorpay QR with a real UPI app. The order turns `PAID` through the webhook, with no human step.
3. Stop the tunnel, pay a second ₹1 order, and check the polling fallback marks it `PAID`.
4. Remove the live webhook and the live keys from the machine afterwards.

- **Tunnel** (layers 2 and 3): use **zrok**, which [Razorpay recommends](https://razorpay.com/docs/webhooks/validate-test). Don't use ngrok: Razorpay blocks `ngrok.io` and several other tunnels. cloudflared is the second choice; Razorpay's page doesn't mention it, so check that a webhook arrives before relying on it.
- Reconciliation demo: upload a sample statement CSV on an admin page (demo-only login).
- ✅ **Done when:** layer 1 marks the demo order `PAID` with no human step, and create, fetch and close work in layer 2. Layer 3 stays open until Razorpay activates the account and QR Codes.

## Phase 17: Release 0.3.0

- README: a "Payments" section with the flow diagram (create → QR → webhook/poll/statement → PAID event), the security rules, and the honest limits from section 1.
- CHANGELOG entry. Upgrade notes from 0.2.0.
- The three new published artifacts: `qr-ivo-payments`, `qr-ivo-razorpay` (plus core and starter as before). Check the bundle lists all of them.
- Release steps from CLAUDE.md Phase 7. Bump to `0.4.0-SNAPSHOT`.
- ✅ **Done when** all of these are true:
  - A live ₹1 Razorpay payment has marked an order `PAID` (Phase 16, layer 3). A test-mode payment isn't enough: test-mode QR codes can't be scanned.
  - The JDBC contract tests (`PaymentStoreContract`) pass on a real PostgreSQL or MySQL database, e.g. with Testcontainers and Docker, using the shipped `schema-*.sql` file. H2's compatibility modes don't count.
  - A fresh project using only Maven Central artifacts starts with payments and Razorpay enabled, and creates a payment request.

---

## Security rules for 0.2.0 and 0.3.0 (never break these)

1. The browser never decides the amount or the payee UPI ID of a payment. Amounts come from the app's server-side order; payees from config or the app's registry, by id.
2. A payment becomes `PAID` only through a verified source: a webhook with a valid signature, a Razorpay API fetch, a reconciled statement line, or an admin.
3. Verify webhook signatures on raw bytes, in constant time, before parsing.
4. Every state change is compare-and-set. Duplicate events are harmless.
5. Amount mismatch, late payment or double payment → `NEEDS_REVIEW`, never `PAID`.
6. Secrets come from the environment, are never logged, and never appear in committed files.
7. Public endpoints reveal only a status word, never amounts, payees or order ids.
8. Keep 0.1.0's protections: the absolute amount cap, the size cap, no `pa` param, local exception handlers.

## Useful prompts

- Start: *"Read CLAUDE.md and PLAN-0.2-0.3.md. First run `mvn clean verify` on main and tell me the test count. Then do Phase 8 only, starting with the CLAUDE.md update it describes. Run `mvn clean verify` and stop when it passes. Don't commit."*
- Next: *"Phase N is committed. Do Phase N+1 only. Same rules."*
