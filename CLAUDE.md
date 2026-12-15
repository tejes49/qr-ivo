# CLAUDE.md — qr-ivo

> For 0.2.0 and later, also read PLAN-0.2-0.3.md.
>
> Project guide for Claude Code. Read this whole file before writing any code.
> Build **one phase at a time**. Finish a phase, make its tests pass, commit, and only then start the next phase.

---

## 1. What is qr-ivo?

**qr-ivo** is a small Java library that lets any Spring Boot app create **UPI payment links and QR codes** with almost no code.

- The developer puts their UPI ID and name in `application.yml`.
- qr-ivo gives them a ready Java bean (`QrIvo`) and a ready endpoint (`/qr-ivo/qr`).
- The customer scans the QR with **any** UPI app (GPay, PhonePe, Paytm, BHIM, bank apps), sees the amount already filled in, and pays.

One-line pitch for the README:
> *qr-ivo: UPI payment QR codes and pay links for Spring Boot, in two lines of config.*

### Maven coordinates

| Module | Coordinates | Published? |
|---|---|---|
| Core (plain Java, no Spring) | `io.github.tejes49:qr-ivo-core` | Yes |
| Spring Boot starter | `io.github.tejes49:qr-ivo-spring-boot-starter` | Yes |
| Sample app | `qr-ivo-sample` | **No** (demo only) |

- GitHub repo: `tejes49/qr-ivo`
- Base Java package: `io.github.tejes49.qrivo` (Java packages can't contain `-`, so it's `qrivo` here)
- Config prefix: `qr-ivo`
- License: Apache-2.0
- The `io.github.tejes49` namespace is already verified on Maven Central (used for kafka-dpdp).

---

## 2. Scope

### What qr-ivo DOES (version 0.1.0)
1. Builds a correct `upi://pay?...` link from payee + amount + note.
2. Validates input (UPI ID format, amount, lengths) and gives clear error messages.
3. Turns the link into a QR image: **PNG** and **SVG**.
4. Spring Boot auto-configuration: reads `qr-ivo.*` properties and creates the `QrIvo` bean automatically.
5. A ready REST endpoint: `GET /qr-ivo/qr` (image) and `GET /qr-ivo/link` (JSON).

### What qr-ivo does NOT do (non-goals, per module)

0.1.0 was fully offline. From 0.2.0 on, the rules depend on the module:

- **`qr-ivo-core`** keeps every 0.1.0 non-goal: offline, no network calls, no database, no Spring, no API keys. It can't confirm payments.
- **`qr-ivo-payments`** (0.3.0) tracks payment status, but makes no network calls and holds no database driver.
- **`qr-ivo-razorpay`** (0.3.0) is the **only** module that makes network calls, and only to Razorpay.
- **The starter** may use a database through optional `spring-jdbc`, only when `qr-ivo.payments.store=jdbc`. An app that only wants QR codes stays offline, with no database and no API keys.

Still forbidden everywhere (never add these):
- ❌ Moving money. qr-ivo never receives, holds or pays out money.
- ❌ Storing card or bank details.
- ❌ Accepting a payee UPI ID from a request. The payee always comes from config (or, from 0.2.0, the app's payee registry, by id). Otherwise anyone could use your server to make QR codes for a scammer's UPI ID.
- ❌ Marking a payment paid without a verified source (a signed gateway webhook, a gateway API fetch, a reconciled bank statement line, or an admin). Showing a QR proves nothing; say this clearly in the README.

---

## 3. Tech stack

| Thing | Choice | Why |
|---|---|---|
| Java | **17** (baseline) | Spring Boot 3 and 4 both need 17+ |
| Spring Boot | Build against **3.5.x**, CI also tests on **4.x** | Most companies are still on 3.x |
| QR library | **ZXing** `core` + `javase` | Standard, Apache-2.0, small |
| Build | **Maven** (multi-module) | Same as kafka-dpdp |
| Tests | JUnit 5, AssertJ, Spring Boot Test | |
| CI | GitHub Actions | Build + test on every push |

Before starting, check Maven Central for the latest patch versions of Spring Boot 3.5.x and ZXing and use those.

**Dependency rules:**
- `qr-ivo-core` depends **only** on ZXing. No Spring, no Jackson, no Lombok.
- `qr-ivo-spring-boot-starter` depends on `qr-ivo-core`, `spring-boot-autoconfigure`, and `spring-boot-configuration-processor` (optional). `spring-web` must be **optional** so the library still works in non-web apps.

---

## 4. Project structure

```
qr-ivo/
├── CLAUDE.md
├── PLAN-0.2-0.3.md                 ← plan for 0.2.0 and 0.3.0
├── README.md
├── LICENSE
├── pom.xml                         ← parent POM (packaging = pom)
├── .github/workflows/ci.yml
│
├── qr-ivo-core/
│   ├── pom.xml
│   └── src/
│       ├── main/java/io/github/tejes49/qrivo/core/
│       │   ├── UpiPayment.java          ← the payment data (immutable, builder)
│       │   ├── UpiValidator.java        ← all validation rules
│       │   ├── UpiLinkBuilder.java      ← builds the upi://pay link
│       │   ├── UpiQrGenerator.java      ← link → PNG / SVG
│       │   ├── QrOptions.java           ← size, margin, error-correction
│       │   └── QrIvoException.java      ← one clear exception type
│       └── test/java/io/github/tejes49/qrivo/core/
│           ├── UpiValidatorTest.java
│           ├── UpiLinkBuilderTest.java
│           └── UpiQrGeneratorTest.java  ← includes QR "scan back" tests
│
├── qr-ivo-payments/                  ← NEW in 0.3.0: payment lifecycle; plain Java, depends on core only
├── qr-ivo-razorpay/                  ← NEW in 0.3.0: Razorpay client + webhooks; depends on payments + Gson
│
├── qr-ivo-spring-boot-starter/       ← wires everything; all new dependencies optional
│   ├── pom.xml
│   └── src/
│       ├── main/java/io/github/tejes49/qrivo/spring/
│       │   ├── QrIvoProperties.java         ← reads qr-ivo.* config
│       │   ├── QrIvo.java                   ← the main bean developers use
│       │   ├── QrIvoAutoConfiguration.java  ← creates beans automatically
│       │   ├── QrIvoWebAutoConfiguration.java
│       │   └── web/QrIvoController.java     ← /qr-ivo/qr and /qr-ivo/link
│       ├── main/resources/META-INF/spring/
│       │   └── org.springframework.boot.autoconfigure.AutoConfiguration.imports
│       └── test/java/io/github/tejes49/qrivo/spring/
│           ├── QrIvoAutoConfigurationTest.java
│           └── QrIvoControllerTest.java
│
└── qr-ivo-sample/                    ← small demo app, NOT published
    ├── pom.xml
    └── src/main/...
```

---

## 5. How the UPI link works (the rules)

A UPI link looks like this:

```
upi://pay?pa=shop@okaxis&pn=Tejes%20Store&am=499.00&cu=INR&tn=Order%20123&tr=ORD123
```

| Param | Meaning | Required? | Java field |
|---|---|---|---|
| `pa` | Payee UPI ID (VPA) | **Yes** | `payeeVpa` |
| `pn` | Payee name | **Yes** | `payeeName` |
| `am` | Amount in rupees | No (if missing, the customer types the amount) | `amount` |
| `cu` | Currency — always `INR` | Always added | — |
| `tn` | Transaction note (shown to the payer) | No | `note` |
| `tr` | Transaction reference (e.g. your order ID) | No | `transactionRef` |
| `mc` | Merchant category code (4 digits) | No (only for merchant accounts) | `merchantCode` |

Added in 0.2.0, all optional (details in PLAN-0.2-0.3.md, Phase 8):

| Param | Meaning | Rule | Java field |
|---|---|---|---|
| `tid` | Transaction ID | Letters/digits/`-`/`_`, max 35 | `transactionId` |
| `url` | Page about the payment | Full `https://` URL, max 256 | `referenceUrl` |
| `mam` | Minimum amount | Same rules as `am`; ≤ `am` when both are set | `minimumAmount` |
| `mode` | UPI mode | Exactly 2 digits | `mode` |
| `purpose` | UPI purpose code | Exactly 2 digits | `purpose` |
| `orgid` | Organisation ID | Exactly 6 digits | `orgId` |
| `mid`, `msid`, `mtid` | Merchant, store, terminal ID | Letters/digits, max 20 | `merchantId`, `storeId`, `terminalId` |
| `sign` | Signature | Added only by the link signer (Phase 9), never set by hand | — |

**Merchant params need `tr`:** if any of `mode`, `orgid`, `mid`, `msid` or `mtid` is set, `transactionRef` is required, in every limit profile.

**Signed links need `mode`, `orgid` and `tr`:** `UpiLinkBuilder.build(payment, signer)` rejects a payment without `mode` or `orgid`, and those two make `tr` required. Signing is off by default; only use a key your PSP or bank has registered with NPCI.

**Payees** (`Payee`, `PayeeRegistry`, both in core): a payee has an `id` (the app's own, never a UPI ID; 1–64 letters, digits, `.`, `-`, `_`), a `vpa`, a `name`, and optional `merchantCode`, `mode`, `orgId`, `merchantId`, `storeId`, `terminalId`, checked with the same rules as `UpiPayment`.

### Link-building rules
1. Always put the params in this order: `pa`, `pn`, `mc`, `tid`, `tr`, `tn`, `am`, `mam`, `cu`, `url`, `mode`, `purpose`, `orgid`, `mid`, `msid`, `mtid`, `sign`. Skip any that are empty. `sign` is always last, so the signed part is everything before `&sign=`. 0.1.0-style payments must give byte-identical links.
2. **Encoding:** encode values with `URLEncoder.encode(value, UTF_8)`, then replace `+` with `%20`. UPI apps expect `%20` for spaces, **not** `+`.
3. **Do not** encode the `@` in the UPI ID. Keep `pa=shop@okaxis` readable (most apps accept both, but readable is safer and matches common QR codes). Write a test for this.
4. **Amount:** use `BigDecimal` only (never `double`). Always print 2 decimal places: `499` → `499.00`. Use `toPlainString()` so it never prints `1E+3`.

### Validation rules (`UpiValidator`)
| Field | Rule | Error message example |
|---|---|---|
| `payeeVpa` | Not blank. Matches `^[a-zA-Z0-9._-]{2,256}@[a-zA-Z0-9]{2,64}$` | `Invalid UPI ID 'shop@': expected format name@bank` |
| `payeeName` | Not blank, max 99 chars (configurable) | `Payee name must not be blank` |
| `amount` | If present: > 0, max 2 decimal places, ≤ `maxAmount` (if `maxAmount` is set), and always ≤ `ABSOLUTE_MAX_AMOUNT` (99999999.99; stops absurd input like `1E+999999999` from using huge memory) | `Amount must be greater than 0` |
| `note` | Max 50 chars (configurable) | `Note is 72 chars; max is 50` |
| `transactionRef` | Max 35 chars (configurable), only letters/digits/`-`/`_` | |
| `merchantCode` | Exactly 4 digits | |

> **Limits are conservative defaults**, not values quoted from NPCI's UPI linking spec. Document them that way in the README. The defaults are constants in `UpiValidator`. The 0.1.0 values were verified with real ₹1 payments in GPay and PhonePe.

**Limit profiles** (`UpiValidator.Limits`, `qr-ivo.limits.profile`):
- `strict`: the 0.1.0 values. `default`: currently the same as `strict`. `lenient`: the same, but notes up to 80 chars.
- Every length limit and `max-amount` can be overridden with `qr-ivo.limits.*` or the `Limits.with...` methods.
- Precedence: `qr-ivo.limits.*` > old properties (`qr-ivo.max-amount`, `qr-ivo.note-max-length`, deprecated) > profile.
- No profile or setting can turn off `ABSOLUTE_MAX_AMOUNT` or the endpoint's 20-character cap on amount text.
- The builder and the `QrIvo` bean apply these limits. The full `UpiPayment` constructor checks formats and `ABSOLUTE_MAX_AMOUNT`, but not lengths or `max-amount`.

- Throw **one** exception type: `QrIvoException` (extends `IllegalArgumentException`) with a clear, human-readable message.
- Collect **all** errors and report them together, not just the first one.

---

## 6. Public API design

### 6.1 Core (plain Java, works without Spring)

```java
UpiPayment payment = UpiPayment.builder()
        .payeeVpa("shop@okaxis")
        .payeeName("Tejes Store")
        .amount(new BigDecimal("499"))
        .note("Order 123")
        .transactionRef("ORD123")
        .build();                       // validates here, throws QrIvoException

String link = UpiLinkBuilder.build(payment);
// upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tr=ORD123&tn=Order%20123&am=499.00&cu=INR

byte[] png = UpiQrGenerator.png(link, QrOptions.defaults());   // 300x300
String svg = UpiQrGenerator.svg(link, QrOptions.ofSize(500));
```

- `UpiPayment` is an immutable `record` with a builder. `build()` calls `UpiValidator`.
- `QrOptions` defaults: size `300`, margin `2`, error correction `M`. Size must be between `100` and `1000`.
- **SVG:** build it by hand from ZXing's `BitMatrix` (one `<rect>` per dark module, or one `<path>`). Don't add another library for this.

### 6.2 Spring Boot (what most users will use)

`application.yml`:
```yaml
qr-ivo:
  payee-vpa: shop@okaxis        # required, unless payees is used; gets the id "default"
  payee-name: Tejes Store       # required with payee-vpa
  merchant-code:                # optional, 4 digits
  mode:                         # optional, 2 digits in quotes, e.g. "05"; required for signing
  org-id:                       # optional, 6 digits in quotes; required for signing
  signing:
    private-key-location:       # optional, e.g. file:/etc/keys/upi.pem; unset = unsigned links
  limits:
    profile: default            # strict, default or lenient
    max-amount:                 # optional, e.g. 100000.00
    note-max-length: 50         # optional, overrides the profile
  qr:
    size: 300
    margin: 2
    error-correction: M         # L, M, Q or H
  web:
    enabled: true               # turn off the /qr-ivo endpoints
    base-path: /qr-ivo
    max-size: 1000              # biggest QR the endpoint will make
    allowed-payees:             # optional list of ids the payee param may name; unset = all
```

Several payees (0.2.0), instead of or next to `payee-vpa`:
```yaml
qr-ivo:
  default-payee: buildkart      # optional if there is a payee "default" or only one payee
  payees:
    buildkart:
      vpa: ${BUILDKART_VPA}
      name: BuildKart
      merchant-code: "5211"     # also: mode, org-id, merchant-id, store-id, terminal-id
    painter-ravi:
      vpa: ${RAVI_VPA}
      name: Ravi Painting Works
```
- Top-level `merchant-code`, `mode` and `org-id` belong to the `payee-vpa` payee. Without `payee-vpa` they fill in what the default payee leaves out. Other payees never inherit them.

The `QrIvo` bean:
```java
@Autowired QrIvo qrIvo;

String link = qrIvo.link(new BigDecimal("499"), "Order 123");
byte[] png  = qrIvo.qrPng(new BigDecimal("499"), "Order 123");
String svg  = qrIvo.qrSvg(new BigDecimal("499"), "Order 123");

// Full control (payee is pre-filled from config):
UpiPayment p = qrIvo.payment()
        .amount(new BigDecimal("499"))
        .transactionRef("ORD123")
        .build();
byte[] png2 = qrIvo.qrPng(p);

// No amount: the customer types it in their app
String openLink = qrIvo.link(null, "Donation");

// Another payee, by id. Unknown id → QrIvoException("Unknown payee 'x'")
String raviLink = qrIvo.forPayee("painter-ravi").link(new BigDecimal("499"), "Painting");
```

### 6.3 REST endpoints (only if `spring-web` is on the classpath)

| Method | Path | Returns |
|---|---|---|
| GET | `/qr-ivo/qr?amount=499&note=Order123&ref=ORD123&format=png&size=300` | `image/png` or `image/svg+xml` |
| GET | `/qr-ivo/link?amount=499&note=Order123&ref=ORD123` | `{"link":"upi://pay?..."}` |

- All query params are optional. `format` defaults to `png`, `size` defaults to `qr-ivo.qr.size`.
- `size` above `qr-ivo.web.max-size` → `400 Bad Request` (stops someone asking for a 100000px image and crashing the server).
- Validation errors (bad amount, bad size/format, `QrIvoException`) → `400` with JSON `{"error":"...message...","errors":["...","..."]}`. All problems are reported together.
- The `@ExceptionHandler` lives **inside** `QrIvoController` (never a global `@ControllerAdvice`), so qr-ivo never changes error handling for the rest of the user's app.
- JSON is written by hand (no Jackson dependency), so the starter works the same on Spring Boot 3 (Jackson 2) and 4 (Jackson 3).
- **There is no UPI ID param.** `payee` (0.2.0) takes a known payee's **id** only; UPI IDs always come from config or the app's registry. (See Non-goals.) An unknown, blank or not-allowed id → `404` with the same JSON format. No `payee` param → the default payee.
- Add headers `Cache-Control: no-store` (each payment QR is different) and `X-Content-Type-Options: nosniff`, on success and error responses.

---

## 7. Spring Boot auto-configuration rules

- `QrIvoAutoConfiguration`:
  - `@AutoConfiguration`
  - `@ConditionalOnClass(UpiLinkBuilder.class)`
  - `@Conditional(OnPayeeConfiguredCondition.class)`: active if `qr-ivo.payee-vpa`, `qr-ivo.payees` or `qr-ivo.default-payee` is set. Otherwise qr-ivo stays silent and creates nothing.
  - `@EnableConfigurationProperties(QrIvoProperties.class)`
  - The `QrIvo` bean is `@ConditionalOnMissingBean` so users can replace it.
  - `PayeeRegistry` (default: `ConfigPayeeRegistry`) and `UpiLinkSigner` (only with `qr-ivo.signing.private-key-location`) are also `@ConditionalOnMissingBean`. An app's own `PayeeRegistry` becomes the only source for `forPayee(id)` and the `payee` param. The default payee still comes from config if it's defined there, otherwise from that registry at startup.
- `QrIvoWebAutoConfiguration`:
  - `@ConditionalOnWebApplication(type = SERVLET)`
  - `@ConditionalOnProperty(prefix = "qr-ivo.web", name = "enabled", matchIfMissing = true)`
- Bad config (e.g. an invalid UPI ID) must **fail at startup** with a clear message, not later at runtime. This is done **without** Bean Validation (no `@Validated`, no `spring-boot-starter-validation`): when the `QrIvo` bean is created, it checks every configured payee (and the limits) with the core `UpiValidator` and throws `QrIvoException`, which stops the context from starting. One set of rules, in core, used everywhere.
  - Errors name the property, e.g. `qr-ivo.payees.painter-ravi.vpa: ...`.
  - With signing on, every configured payee must have a `mode` and an `org-id`.
  - Payees from an app's own registry are checked when they're looked up. A bad one is a server error (`500`), not a `400`.
- Register both classes in `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
- Add `spring-boot-configuration-processor` (optional) so IntelliJ / VS Code auto-complete `qr-ivo.*` in application.yml.

---

## 8. Build phases (do them in order)

### Phase 0: Project setup
- [ ] Create the folder structure from section 4.
- [ ] Parent `pom.xml`: groupId, version `0.1.0-SNAPSHOT`, Java 17, `dependencyManagement` (Spring Boot BOM, ZXing), modules.
- [ ] Fill in POM metadata Maven Central needs: `name`, `description`, `url`, `licenses`, `developers`, `scm`.
- [ ] `.gitignore`, `LICENSE` (Apache-2.0), empty `README.md`.
- [ ] `.github/workflows/ci.yml`: run `mvn -B verify` on Java 17 and 21.
- ✅ **Done when:** `mvn clean verify` passes with no code yet.

### Phase 1: Core model + validation
- [ ] `QrIvoException`
- [ ] `UpiPayment` record + builder
- [ ] `UpiValidator` with every rule from section 5
- [ ] Tests: valid payment, each invalid field, multiple errors reported together, amount `0`, `-1`, `10.999`, `null` (allowed).
- ✅ **Done when:** all validation tests pass.

### Phase 2: Link builder
- [ ] `UpiLinkBuilder.build(UpiPayment)`
- [ ] Tests:
  - spaces become `%20` (not `+`)
  - `&`, `#`, `=` in the note are encoded
  - `@` in the UPI ID stays as `@`
  - `499` → `am=499.00`; `1000` never prints as `1E+3`
  - no amount → no `am=` param
  - Tamil / Hindi characters in the name or note are encoded correctly (UTF-8)
  - param order is always the same
- ✅ **Done when:** all link tests pass.

### Phase 3: QR generator
- [ ] `QrOptions`, `UpiQrGenerator.png()` and `.svg()`
- [ ] **Scan-back test (most important):** generate a PNG, read it back with ZXing's `MultiFormatReader`, and assert the decoded text equals the original link. Do this for several payments, including Unicode notes.
- [ ] Test: SVG starts with `<svg` and has the right `width` / `height`.
- [ ] Test: size outside 100–1000 → `QrIvoException`.
- ✅ **Done when:** a generated QR decodes back to the exact link.

### Phase 4: Spring Boot auto-configuration
- [ ] `QrIvoProperties`, `QrIvo` bean, `QrIvoAutoConfiguration`, the `.imports` file
- [ ] Tests with `ApplicationContextRunner`:
  - no `qr-ivo.payee-vpa` → no `QrIvo` bean
  - valid config → `QrIvo` bean exists and makes correct links
  - invalid UPI ID in config → context fails to start
  - user-defined `QrIvo` bean → ours backs off
- ✅ **Done when:** all auto-config tests pass.

### Phase 5: Web endpoints
- [ ] `QrIvoController`, `QrIvoWebAutoConfiguration`
- [ ] Tests (`@WebMvcTest` or MockMvc):
  - `/qr-ivo/qr` returns `image/png` and the image decodes to the right link
  - `format=svg` returns `image/svg+xml`
  - bad amount → `400` with JSON error
  - `size=5000` → `400`
  - `qr-ivo.web.enabled=false` → endpoints don't exist
  - a request with a `pa` param is ignored (payee still from config)
- ✅ **Done when:** all web tests pass.

### Phase 6: Sample app + README
- [ ] `qr-ivo-sample`: a tiny Spring Boot app with one HTML page showing a QR for ₹1 and a "Pay with UPI" button (link).
- [ ] **Real-phone test:** scan the sample QR with GPay and PhonePe, pay **₹1 to your own UPI ID**, and confirm the amount and note show correctly. Also test the "Pay" button on an Android phone.
- [ ] README (see section 10).
- ✅ **Done when:** a real ₹1 payment works from the sample app.

### Phase 7: Publish 0.1.0
- [ ] Add a `release` profile: `maven-source-plugin`, `maven-javadoc-plugin`, `maven-gpg-plugin`, `central-publishing-maven-plugin` (same setup as kafka-dpdp).
- [ ] Skip publishing for `qr-ivo-sample` (`<maven.deploy.skip>true</maven.deploy.skip>` and skip in the central plugin).
- [ ] Set version to `0.1.0`, tag `v0.1.0`, run `mvn -P release clean deploy`.
- [ ] Check both artifacts appear on central.sonatype.com.
- [ ] Test in a brand-new Spring Boot project that only adds the dependency from Maven Central.
- [ ] Set version to `0.2.0-SNAPSHOT`.
- ✅ **Done when:** a fresh project can use `io.github.tejes49:qr-ivo-spring-boot-starter:0.1.0`.

---

## 9. Coding rules

- Money is **always** `BigDecimal`. Never `double` or `float`.
- Core classes are `final` with private constructors where they're just static helpers.
- No Lombok. Records and plain Java only.
- Every public class and method gets a short Javadoc (the release build fails without it).
- Error messages must tell the user **what was wrong and what's expected**.
- Never log the full payment link at `INFO` level; use `DEBUG`.
- Keep `qr-ivo-core` free of Spring. If you're about to import `org.springframework` in core, stop.
- Each phase = its own git commit (or a few small ones) with a clear message, e.g. `feat(core): add UPI link builder`.
- **Never** add `Co-Authored-By` or any Claude/Anthropic trailer (e.g. "Generated with Claude Code") to commit messages or PR descriptions.

### Useful commands
```bash
mvn clean verify                         # build + all tests
mvn -pl qr-ivo-core test                  # only core tests
mvn -pl qr-ivo-sample spring-boot:run     # run the demo app
mvn -P release clean deploy              # publish (Phase 7 only)
```

---

## 10. README outline

1. **Title + one-line pitch** + Maven Central badge
2. **What it does:** 3 bullets + a QR screenshot
3. **Quick start:** dependency, 2 lines of YAML, `qrIvo.qrPng(...)`
4. **REST endpoints:** table + example `<img src="/qr-ivo/qr?amount=499">`
5. **Plain Java usage** (without Spring)
6. **All configuration options:** table
7. **Important limits:**
   - qr-ivo does **not** confirm payments; use a payment gateway for that.
   - Use a **merchant** UPI ID for business use; some apps limit or warn on link payments to personal UPI IDs.
   - Works with any UPI app.
8. **Roadmap**
9. **License**

---

## 11. Roadmap (after 0.1.0)

The plan for the next two releases is in **PLAN-0.2-0.3.md**. Build only the phase you were asked for.

- **0.2.0** (phases 8–11): merchant link params, configurable limits, link signer, multiple payees
- **0.3.0** (phases 12–17): payment lifecycle, reconciliation, Razorpay, database store

Ideas for after 0.3.0 (don't build these now):
- Logo in the middle of the QR, custom colours, Base64 data-URL helper (`data:image/png;base64,...`)
- Thymeleaf helper so templates can do `<img th:src="${#qrivo.qr(499)}">`
- Optional app-specific links (GPay / PhonePe), after testing on real phones
- Printable "Scan & Pay" poster (PDF) with shop name and QR

---

## 12. Before you start: checklist

- [ ] Search GitHub and Maven Central for "qr-ivo" to make sure the name is free.
- [ ] Check the latest Spring Boot 3.5.x and ZXing versions.
- [ ] Have your GPG key and Central Portal token from kafka-dpdp ready.
- [ ] Have a UPI ID ready for the ₹1 real-phone test.
