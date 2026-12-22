# qr-ivo

**UPI payment QR codes and pay links for Spring Boot, in two lines of config.**

[![Maven Central](https://img.shields.io/maven-central/v/io.github.tejes49/qr-ivo-spring-boot-starter?label=Maven%20Central)](https://central.sonatype.com/artifact/io.github.tejes49/qr-ivo-spring-boot-starter)
[![CI](https://github.com/tejes49/qr-ivo/actions/workflows/ci.yml/badge.svg)](https://github.com/tejes49/qr-ivo/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)

> [!IMPORTANT]
> **qr-ivo does not confirm payments.** It only creates the QR code and link. It never
> sees the money, never talks to a bank, and cannot tell you whether the customer paid.
> To know that a payment succeeded, use a payment gateway (Razorpay, Cashfree, PayU, …)
> or check your bank statement. [Read more](#important-limits).

## What it does

- **Builds correct `upi://pay` links** from your UPI ID, an amount and a note, with clear errors for bad input.
- **Draws QR codes** as PNG or SVG that any UPI app (GPay, PhonePe, Paytm, BHIM, bank apps) can scan, with the amount already filled in.
- **Spring Boot auto-configuration**: a ready `QrIvo` bean and a ready `GET /qr-ivo/qr` endpoint. No API keys, no sign-up, works fully offline.
- **More when you need it** (from 0.2.0): [several payees](#several-payees-from-020), [merchant link params](#more-link-params-from-020), [limit profiles](#limits-and-profiles) and [signed links](#signed-links-from-020).

Coming from 0.1.0? See [Upgrading from 0.1.0](#upgrading-from-010) and the [changelog](CHANGELOG.md).

<!-- TODO: add a screenshot of the sample app here (docs/sample.png) after the real-phone test. -->

## Quick start

**1. Add the dependency** (Java 17+; tested with Spring Boot 3.5.16 and 4.2.0):

```xml
<dependency>
    <groupId>io.github.tejes49</groupId>
    <artifactId>qr-ivo-spring-boot-starter</artifactId>
    <version>0.2.0</version>
</dependency>
```

Gradle: `implementation("io.github.tejes49:qr-ivo-spring-boot-starter:0.2.0")`

> **Note:** the `/qr-ivo` endpoints need `spring-boot-starter-web` in your app; the `QrIvo` bean works without it.

**2. Add two lines to `application.yml`:**

```yaml
qr-ivo:
  payee-vpa: shop@okaxis      # your UPI ID
  payee-name: Tejes Store     # the name customers see
```

**3. Use it.** Put a QR code in any page:

```html
<img src="/qr-ivo/qr?amount=499&note=Order%20123" alt="Scan to pay ₹499">
```

…or call the bean from Java:

```java
@Autowired QrIvo qrIvo;

String link = qrIvo.link(new BigDecimal("499"), "Order 123");
// upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tn=Order%20123&am=499.00&cu=INR

byte[] png = qrIvo.qrPng(new BigDecimal("499"), "Order 123");
String svg = qrIvo.qrSvg(new BigDecimal("499"), "Order 123");

String open = qrIvo.link(null, "Donation");   // no amount: the customer types it

// Full control (payee, merchant code and limits are pre-filled from config)
UpiPayment payment = qrIvo.payment()
        .amount(new BigDecimal("499"))
        .note("Order 123")
        .transactionRef("ORD123")
        .build();
byte[] png2 = qrIvo.qrPng(payment);
```

Invalid input throws `QrIvoException` (an `IllegalArgumentException`) listing **every** problem,
e.g. `Invalid UPI payment (2 problems): Amount must be greater than 0, but was -1; Note is 72 chars; max is 50`.

If the config is wrong, the app **fails at startup** with a message naming the property:

```
Invalid qr-ivo configuration: qr-ivo.payee-vpa: Invalid UPI ID 'shop@': expected format name@bank
```

If no payee is configured at all (`payee-vpa`, `payees` or `default-payee`), qr-ivo does nothing and creates no beans.

## REST endpoints

Added automatically in servlet (Spring MVC) apps. Turn them off with
`qr-ivo.web.direct-links.enabled: false`. With Razorpay (from 0.3.0) they are
[off unless you turn them on](#tracking-payments-in-spring-boot-from-030).

| Method | Path | Returns |
|---|---|---|
| GET | `/qr-ivo/qr?amount=499&note=Order123&ref=ORD123&format=png&size=300` | `image/png` or `image/svg+xml` |
| GET | `/qr-ivo/link?amount=499&note=Order123&ref=ORD123` | `{"link":"upi://pay?..."}` |

All parameters are optional:

| Param | Meaning | Default |
|---|---|---|
| `amount` | Amount in rupees, e.g. `499` or `499.50`. Leave out to let the customer type it. | none |
| `note` | Note shown to the customer | none |
| `ref` | Your transaction reference, e.g. an order ID (letters, digits, `-`, `_`) | none |
| `payee` | ID of a [configured payee](#several-payees-from-020), never a UPI ID (from 0.2.0) | the default payee |
| `format` | `png` or `svg` (`/qr` only) | `png` |
| `size` | Width and height in pixels, up to `qr-ivo.web.max-size` (`/qr` only) | `qr-ivo.qr.size` |

```html
<img src="/qr-ivo/qr?amount=499&note=Order%20123" width="300" height="300" alt="Scan to pay ₹499">
<a href="upi://pay?...">Pay with UPI</a>  <!-- get the href from /qr-ivo/link -->
```

Bad input returns `400` with every problem listed:

```json
{"error":"Invalid UPI payment (2 problems): Size 5000 is too large; max is 1000; Invalid amount 'abc': expected a number like 499 or 499.50",
 "errors":["Size 5000 is too large; max is 1000","Invalid amount 'abc': expected a number like 499 or 499.50"]}
```

Security by design:

- **A request can never supply a UPI ID.** The `payee` parameter only picks one of the payees you set up,
  by ID, so nobody can use your server to make QR codes that pay someone else. A `?pa=…` in the request is ignored.
- An unknown, blank or not-allowed `payee` returns `404` in the same JSON format. It never falls back to the
  default payee. Use `qr-ivo.web.allowed-payees` to limit which IDs a request may name.
- Responses carry `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`.
- Requested sizes are capped (`qr-ivo.web.max-size`) and absurd amounts are rejected before any work is done.
- The error handler applies **only** to qr-ivo's own endpoints; your app's error handling is untouched.

Want different endpoints? Define your own `QrIvoController` bean and qr-ivo's backs off.

## Plain Java usage (without Spring)

Use `qr-ivo-core` directly. Its only dependency is ZXing core.

```xml
<dependency>
    <groupId>io.github.tejes49</groupId>
    <artifactId>qr-ivo-core</artifactId>
    <version>0.2.0</version>
</dependency>
```

```java
UpiPayment payment = UpiPayment.builder()
        .payeeVpa("shop@okaxis")
        .payeeName("Tejes Store")
        .amount(new BigDecimal("499"))
        .note("Order 123")
        .transactionRef("ORD123")
        .build();                                   // validates; throws QrIvoException

String link = UpiLinkBuilder.build(payment);
// upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tr=ORD123&tn=Order%20123&am=499.00&cu=INR

byte[] png = UpiQrGenerator.png(link, QrOptions.defaults());        // 300 x 300
String svg = UpiQrGenerator.svg(link, QrOptions.ofSize(500));
```

Optional limits: `.limits(UpiValidator.Limits.defaults().withMaxAmount(new BigDecimal("1000")).withNoteMaxLength(80))`.

## Several payees (from 0.2.0)

One app can collect money for more than one payee, e.g. a marketplace and its sellers:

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

```java
String link = qrIvo.link(new BigDecimal("499"), "Order 123");               // the default payee
String ravi = qrIvo.forPayee("painter-ravi").link(new BigDecimal("499"), "Painting");
```

```html
<img src="/qr-ivo/qr?payee=painter-ravi&amount=499" alt="Scan to pay Ravi ₹499">
```

- Each payee can also set `mode`, `org-id`, `merchant-id`, `store-id` and `terminal-id`.
- `forPayee` throws `QrIvoException` for an unknown ID; `findPayee` returns an empty `Optional` instead.
- `default-payee` is optional if there is only one payee or one is called `default`. The payee from
  `qr-ivo.payee-vpa` has the ID `default`, and you can use it together with `payees`.
- Top-level `merchant-code`, `mode` and `org-id` belong to the `payee-vpa` payee. Without `payee-vpa`, they
  fill in what the default payee leaves out. Other payees never inherit them.
- Every configured payee is checked at startup, and errors name the property, e.g.
  `qr-ivo.payees.painter-ravi.vpa: Invalid UPI ID …`.

> [!IMPORTANT]
> **Build and use a payment with the same `forPayee(...)` result.** The money goes to the payee *inside* the
> payment, not to the one you call `link` or `qrPng` on.

```java
QrIvo ravi = qrIvo.forPayee("painter-ravi");
UpiPayment payment = ravi.payment()          // not qrIvo.payment(): that one pays the default payee
        .amount(new BigDecimal("499")).transactionRef("ORD123").build();
byte[] png = ravi.qrPng(payment);
```

### Payees from your database

Define a `PayeeRegistry` bean. It replaces the configured payees for `forPayee(id)` and the `payee` parameter:

```java
@Bean
PayeeRegistry sellers(SellerRepository sellers) {
    return id -> sellers.findActiveById(id)
            .map(s -> Payee.builder(id).vpa(s.getUpiId()).name(s.getShopName()).build());
}
```

- The ID may come straight from a web request. Return only payees who may receive money right now.
- You still need `payee-vpa`, `payees` or `default-payee` in config. The default payee comes from config if it
  is defined there, otherwise from your registry, at startup.
- Registry payees are checked each time they are looked up. The endpoints answer a bad one with `500`.
- To keep the configured payees as well, create a `new ConfigPayeeRegistry(properties)` (from the `QrIvoProperties`
  bean) inside yours and ask it first.

## More link params (from 0.2.0)

`UpiPayment` supports the params merchant accounts use. All are optional:

| Param | Builder method | Rule |
|---|---|---|
| `tid` | `transactionId` | Letters, digits, `-`, `_`; max 35 |
| `url` | `referenceUrl` | Full `https://` URL; max 256 |
| `mam` | `minimumAmount` | Same rules as the amount, and not more than it |
| `mode` | `mode` | 2 digits, e.g. `01` static QR, `02` secure QR, `04` intent, `05` secure intent |
| `purpose` | `purpose` | 2 digits |
| `orgid` | `orgId` | 6 digits |
| `mid`, `msid`, `mtid` | `merchantId`, `storeId`, `terminalId` | Letters and digits; max 20 |

```java
UpiPayment payment = qrIvo.payment()
        .amount(new BigDecimal("499"))
        .minimumAmount(new BigDecimal("100"))
        .transactionRef("ORD123")
        .referenceUrl("https://shop.example/orders/123")
        .build();
```

**A transaction ref is required** as soon as `mode`, `orgid`, `mid`, `msid` or `mtid` is set, whether on the
payment or in the payee's config. `qrIvo.link(amount, note)` has no ref, so use `payment()` for such payees,
and pass `ref` to the endpoints. Use values from your bank or PSP; don't make them up.

In YAML, put codes in quotes: without them, `mode: 05` is read as the number 5 and rejected.

## Signed links (from 0.2.0)

Some merchant setups need links with a `sign` parameter. qr-ivo can add it using your RSA private key
(`SHA256withRSA` over the whole link, Base64, always the last parameter).

> [!IMPORTANT]
> **Signing only helps if this key is registered with NPCI through your PSP or bank. qr-ivo does not issue keys.**

> [!WARNING]
> Only enable signing with a key your PSP or bank has registered with NPCI.
> A signature from an unregistered key can make UPI apps warn about or block the payment,
> which is worse than an unsigned link. Signing is off by default.
>
> Tested Dec 2026: Google Pay shows 'Cannot pay with this QR code' for a test link signed with an unregistered key
> and a placeholder `orgid`.

```yaml
qr-ivo:
  mode: "05"            # required for signing; keep the quotes
  org-id: "123456"      # required for signing; from your PSP or bank
  signing:
    private-key-location: file:/etc/keys/upi.pem   # unencrypted PKCS#8 PEM
```

Every link and QR code is then signed. If the key can't be read, or `mode` or `org-id` is missing, the app
fails at startup; with [several payees](#several-payees-from-020), each needs its own. Keep the key file out of your repository and readable only by the app.

Signed links also need a **transaction ref**. Use `qrIvo.payment()...transactionRef("ORD123").build()`
instead of `qrIvo.link(amount, note)`, and always pass `ref` to the endpoints. Without it you get a
`QrIvoException` (`400` from the endpoints).

If the key lives in a key store or HSM, define your own `UpiLinkSigner` bean; it replaces the key file.
In plain Java, use `UpiLinkBuilder.build(payment, new RsaUpiLinkSigner(privateKey))`
with `mode`, `orgId` and `transactionRef` set on the payment.

A signature makes the QR code denser (about 85–97 modules wide instead of 35–60), so the same `size` gives
smaller dots. If phones struggle to scan it, use a larger `size` and test with the UPI apps you care about.

## All configuration options

| Property | Default | Description |
|---|---|---|
| `qr-ivo.payee-vpa` | — | **Required**, unless you use `payees`. Your UPI ID, e.g. `shop@okaxis`. |
| `qr-ivo.payee-name` | — | **Required** with `payee-vpa`. Name shown to the customer. |
| `qr-ivo.merchant-code` | — | 4-digit merchant category code. Merchant UPI accounts only. |
| `qr-ivo.mode` | — | 2-digit UPI mode, e.g. `"05"`. Required for signing; makes `ref` required. From 0.2.0. |
| `qr-ivo.org-id` | — | 6-digit organisation ID. Required for signing; makes `ref` required. From 0.2.0. |
| `qr-ivo.payees.<id>.*` | — | More payees: `vpa`, `name`, and optionally `merchant-code`, `mode`, `org-id`, `merchant-id`, `store-id`, `terminal-id`. From 0.2.0; see [Several payees](#several-payees-from-020). |
| `qr-ivo.default-payee` | `default`, or the only payee | ID of the payee used when none is named. From 0.2.0. |
| `qr-ivo.limits.profile` | `default` | `strict`, `default` or `lenient`. From 0.2.0; see [Limits and profiles](#limits-and-profiles). |
| `qr-ivo.limits.max-amount` | no limit | Largest amount per payment, e.g. `100000.00`. |
| `qr-ivo.limits.note-max-length` | `50` | Longest note, in characters. |
| `qr-ivo.limits.payee-name-max-length` | `99` | Longest payee name. |
| `qr-ivo.limits.transaction-ref-max-length` | `35` | Longest transaction ref. |
| `qr-ivo.limits.transaction-id-max-length` | `35` | Longest transaction ID. |
| `qr-ivo.limits.reference-url-max-length` | `256` | Longest reference URL. |
| `qr-ivo.limits.merchant-id-max-length` | `20` | Longest merchant, store or terminal ID. |
| `qr-ivo.max-amount`, `qr-ivo.note-max-length` | — | **Deprecated** since 0.2.0. Still work; use `qr-ivo.limits.*`. |
| `qr-ivo.signing.private-key-location` | — | RSA private key (unencrypted PKCS#8 PEM) that signs links. From 0.2.0; see [Signed links](#signed-links-from-020). |
| `qr-ivo.qr.size` | `300` | QR width and height in pixels (100–1000). |
| `qr-ivo.qr.margin` | `2` | Quiet zone around the code, in modules (0–20). |
| `qr-ivo.qr.error-correction` | `M` | `L`, `M`, `Q` or `H`. Higher survives more damage but is denser. |
| `qr-ivo.web.enabled` | `true` | Expose qr-ivo's REST endpoints. `false` turns off all of them, the payment and webhook endpoints included. |
| `qr-ivo.web.direct-links.enabled` | `true`; `false` with Razorpay | Expose `/qr` and `/link`. Doesn't affect the payment and webhook endpoints. From 0.3.0. |
| `qr-ivo.web.base-path` | `/qr-ivo` | Base path of the endpoints. |
| `qr-ivo.web.max-size` | `1000` | Largest `size` a request may ask for (100–1000). |
| `qr-ivo.web.allowed-payees` | every payee | IDs the `payee` parameter may name. Requests without it still use the default payee. From 0.2.0. |
| `qr-ivo.payments.enabled` | `false` | Track payment requests; needs `qr-ivo-payments`. From 0.3.0; see [Tracking payments](#tracking-payments-in-spring-boot-from-030). |
| `qr-ivo.payments.store` | `memory` | `memory` (tests and demos only) or `jdbc`. |
| `qr-ivo.payments.expiry` | `35m` | How long a request can be paid. With Razorpay, longer than `close-by`. |
| `qr-ivo.payments.reference-prefix` | none | Letters and digits in front of every reference, e.g. `BK`. |
| `qr-ivo.payments.scheduler-enabled` | `true` | Run the expiry, retry and polling jobs. |
| `qr-ivo.razorpay.enabled` | `false` | Razorpay QR codes and webhook; needs `qr-ivo-razorpay` and `payments.enabled`. From 0.3.0. |
| `qr-ivo.razorpay.key-id`, `key-secret`, `webhook-secret` | — | **Required** with Razorpay. Only from environment variables or a secret store. |
| `qr-ivo.razorpay.close-by` | `30m` | How long a Razorpay QR code can be paid (3 minutes to 2 hours). |
| `qr-ivo.razorpay.poll-interval` | `2m` | How often Razorpay is asked about pending payments (at least 10 seconds). |

IntelliJ and VS Code auto-complete these in `application.yml`.

### Limits and profiles

The length limits are **conservative defaults**, not numbers quoted from NPCI's UPI linking
specification. They were chosen to work in common UPI apps and were checked with real ₹1
payments in GPay and PhonePe. UPI apps may still shorten a long name or note on screen.

A profile (from 0.2.0) is a starting set of limits. Any single limit can be changed on top of it:

```yaml
qr-ivo:
  limits:
    profile: lenient          # strict | default | lenient
    max-amount: 100000.00
    note-max-length: 60       # overrides the profile
```

| Profile | Limits |
|---|---|
| `strict` | The 0.1.0 values, shown below |
| `default` | Currently the same as `strict` |
| `lenient` | Same, but notes up to 80 characters. Some UPI apps may shorten or reject them |

**Which setting wins:** `qr-ivo.limits.*`, then the deprecated `qr-ivo.max-amount` and `qr-ivo.note-max-length`,
then the profile.

| Field | Rule | Configurable? |
|---|---|---|
| UPI ID (`pa`) | `name@bank`: 2–256 of `a-z A-Z 0-9 . _ -`, then `@`, then 2–64 letters/digits | No |
| Payee name (`pn`) | Not blank, max **99** characters | Length |
| Note (`tn`) | Max **50** characters | Length |
| Transaction ref (`tr`) | Max **35** characters: letters, digits, `-`, `_` | Length |
| Merchant code (`mc`) | Exactly 4 digits | No |
| Amount (`am`) | > 0, at most 2 decimal places, at most `max-amount` if set | `max-amount` |
| Any amount | Never above ₹99,999,999.99: a hard cap that rejects absurd input | No, in any profile |

The other params are in [More link params](#more-link-params-from-020); their lengths are configurable too.
In plain Java, use `UpiValidator.Limits.strict()`, `.defaults()` or `.lenient()` and its `with…` methods.

Lengths count Unicode code points, not UTF-8 bytes, so Hindi or Tamil text isn't counted three times over.
Each QR module gets at least 2 pixels, so a very long name or note needs a bigger `size`;
the error message tells you the minimum.

## Matching bank statements (from 0.3.0)

> Not released yet. It will be in the new module `qr-ivo-payments`.

If customers pay straight to your UPI ID, without a gateway, qr-ivo can look for their payments in a CSV
statement that you download from your bank. Every payment request has its own reference, which is sent in the
note; qr-ivo searches for it in each credit line and compares the amount.

```java
// Give a daily statement time to arrive: a payment found after the expiry always needs review.
PaymentService payments = PaymentService.builder(store, payees).expiry(Duration.ofDays(3)).build();
StatementReconciler reconciler = new StatementReconciler(payments);

StatementMapping mapping = StatementMapping.builder()
        .skipRows(1)                                // headings
        .dateColumn(1).dateFormat("dd/MM/yyyy")     // columns are counted from 1
        .narrationColumn(2)
        .amountColumn(5)                            // money coming in
        .build();

// Step 1: only read. Nothing changes, so you can show the report to an admin first.
ReconciliationReport report = reconciler.reconcile(inputStream, mapping);

// Step 2: store it, once the admin agrees.
for (ReconciledLine line : report.lines(ReconciledLine.Result.MATCHED)) {
    reconciler.confirm(line);       // only the matches the admin accepted: PAID
}
reconciler.apply(report);           // late, wrong or double payments: NEEDS_REVIEW
```

`apply` also takes a list, to store only some lines. Applying the same report twice, or an overlapping
statement, is safe: each line is recorded once.

- **Check a real statement of your bank first.** Every bank writes the narration differently, and some cut the
  note or leave it out. Make a ₹1 payment and check that the whole reference is in the CSV file. If it isn't,
  this can't work with that bank.
- **No guessing.** A reference that is cut, or split over two lines, is `UNMATCHED`.
- **An admin decides.** `apply` leaves matches alone, unless you create the reconciler with `autoConfirm` set to
  `true`; then it marks them as `PAID` and you don't need `confirm`.
- **Problems never become `PAID`.** Late payments, wrong amounts and double payments only get a review. The
  request becomes `NEEDS_REVIEW`; one that was already paid or cancelled keeps its status.
- **Protect the upload.** qr-ivo has no upload endpoint on purpose: whoever can upload a statement can make
  orders count as paid. Put yours behind your admin login.
- **Look at the report before you apply it**, also at `report.problems()`, the rows that couldn't be read. Many
  problems or wrong amounts mean that the mapping is wrong.

## Razorpay QR codes (from 0.3.0)

> Not released yet. It will be in the new module `qr-ivo-razorpay`.

With a Razorpay account, every payment gets its own QR code for exactly one payment of exactly that amount, and
Razorpay tells your server when it is paid. The money goes to your Razorpay account.

```java
RazorpayClient client = RazorpayClient.builder(
        System.getenv("RAZORPAY_KEY_ID"), System.getenv("RAZORPAY_KEY_SECRET")).build();
PaymentService payments = PaymentService.builder(store, payees).expiry(Duration.ofMinutes(35)).build();
RazorpayGateway gateway = new RazorpayGateway(client, payments);        // QR codes close after 30 minutes

PaymentRequest request = payments.create("ORD1", amountFromYourDatabase, "shop").request();
GatewayQr qr = gateway.createQr(request).gatewayQr();
Optional<byte[]> png = RazorpayGateway.qrPng(qr, QrOptions.defaults()); // if empty, show qr.imageUrl()
```

In your webhook endpoint, pass on the body **as raw bytes**, before anything parses it:

```java
RazorpayWebhookHandler webhook = new RazorpayWebhookHandler(
        new RazorpayWebhookVerifier(System.getenv("RAZORPAY_WEBHOOK_SECRET")), store, payments);
// REJECTED: answer 400. IGNORED or RECORDED: answer 200.
RazorpayWebhookHandler.Result result = webhook.handle(rawBody, signatureHeader);    // X-Razorpay-Signature
```

- **Ask Razorpay to turn on QR codes** for your account first; they are off by default. To let qr-ivo draw the QR
  code itself, also ask for `qr_image_content`. Without it you get an image URL.
- **Show the Razorpay QR code only**, not the link that `PaymentService` returns. That link pays the payee's UPI ID
  directly, and Razorpay never hears of it.
- **Let the request expire a few minutes after the QR code closes**, as above. Otherwise a payment in the last
  second can be reported too late and needs review.
- **Keep all three secrets out of your code and config files.** The webhook secret is not the key secret, and test
  and live mode have different ones.
- **If a webhook could have been missed,** `gateway.checkPayments(request)` asks Razorpay.

## Tracking payments in Spring Boot (from 0.3.0)

> Not released yet. Everything in this section is off by default.

The starter can track each order's payment request for you: store it, show its QR code, take Razorpay's
webhook, expire it, and tell your code through Spring events. Add the modules you need next to the starter;
an app that only makes QR codes needs neither and is not changed at all.

```xml
<dependency>
    <groupId>io.github.tejes49</groupId>
    <artifactId>qr-ivo-payments</artifactId>
    <version>0.3.0</version>
</dependency>
<dependency>                                <!-- only for Razorpay -->
    <groupId>io.github.tejes49</groupId>
    <artifactId>qr-ivo-razorpay</artifactId>
    <version>0.3.0</version>
</dependency>
```

```yaml
qr-ivo:
  payee-vpa: shop@okaxis
  payee-name: BuildKart
  payments:
    enabled: true
    store: jdbc                  # memory (tests and demos only) or jdbc
    expiry: 35m                  # with Razorpay: longer than razorpay.close-by
    reference-prefix: BK
  razorpay:
    enabled: true
    key-id: ${RAZORPAY_KEY_ID}               # secrets only from the environment
    key-secret: ${RAZORPAY_KEY_SECRET}
    webhook-secret: ${RAZORPAY_WEBHOOK_SECRET}
    close-by: 30m                # 3 minutes to 2 hours
    poll-interval: 2m            # in case a webhook is missed
```

In your own checkout, with the price from **your own database**, never from the browser:

```java
@Autowired PaymentService payments;
@Autowired RazorpayGateway razorpay;          // only with Razorpay

PaymentRequest request = payments.create(order.id(), order.total(), "default", "Order " + order.id()).request();
request = razorpay.createQr(request);          // only with Razorpay
// In the page: <img src="/qr-ivo/payments/{request.id()}/qr">, and poll /qr-ivo/payments/{request.id()}/status
```

Then mark the order as paid when qr-ivo says so:

```java
@EventListener
void paid(QrIvoPaymentPaidEvent event) {
    orders.markPaid(event.payment().orderId());   // must be safe to run twice
}
```

- **Events come at least once.** `QrIvoPaymentPaidEvent`, `QrIvoPaymentExpiredEvent` and
  `QrIvoPaymentNeedsReviewEvent` are published after the change is stored. If your listener throws, qr-ivo
  publishes the event again later (after 1 minute, then 2, 4 … up to 1 hour, 10 times), so make it idempotent:
  "mark order 123 as paid" is fine, "add 1 to the sales count" is not.
- **Use a plain `@EventListener`.** Don't use `@TransactionalEventListener` or `@Async` for these events: their
  failures never reach qr-ivo, so an order update that failed would **not** be tried again.
- **Keep listeners quick.** They run on the thread that changed the payment, which may be Razorpay's webhook;
  Razorpay counts an answer after 5 seconds as failed.
- **Check the status in `onNeedsReview`.** It is usually `NEEDS_REVIEW`, but stays `PAID` after a second payment
  and `CANCELLED` after a payment for a cancelled request: those usually mean a refund, not an unpaid order.

| Method + path | What |
|---|---|
| `GET /qr-ivo/payments/{id}/qr?format=png\|svg&size=` | The request's QR code. `404` if unknown, `410` if it can no longer be paid |
| `GET /qr-ivo/payments/{id}/status` | `{"status":"PENDING"}`, and nothing else: no amount, payee or order ID |
| `POST /qr-ivo/webhooks/razorpay` | Razorpay's webhook (only with Razorpay) |

- **No endpoint creates or confirms a payment.** Call `payments.create(...)` from your checkout, and
  `payments.confirmManually(id, note)` behind your own admin login. `{id}` is the request's random ID, never the
  order ID or the reference.
- **With Razorpay, only Razorpay's QR code is shown.** The link from `PaymentService` pays your UPI ID directly,
  and Razorpay would never hear of it. Without a Razorpay QR yet, `/qr` answers `503` and never falls back to that
  link; once Razorpay's QR has closed, it answers `410`. If Razorpay sent only an image URL, `/qr` redirects to it.
- **The plain `/qr-ivo/qr` and `/qr-ivo/link` endpoints are off with Razorpay**, for the same reason: payments
  through them go straight to your UPI ID and are never confirmed. If you still need them, for example for a
  donation page, set `qr-ivo.web.direct-links.enabled: true`; qr-ivo then logs a warning at startup. The `QrIvo`
  bean works either way.
- **The webhook** reads the body as raw bytes and checks `X-Razorpay-Signature` before anything parses it. In
  Razorpay's dashboard, add `https://your-app/qr-ivo/webhooks/razorpay` with the event `qr_code.credited` and the
  same webhook secret. With Spring Security, allow that path without login and without a CSRF token: the signature
  is the proof.
- **After `payments.cancel(id)`, call `razorpay.closeQr(request)`**, so nobody can still pay the old QR code.
- **Background jobs** run on qr-ivo's own thread, without `@EnableScheduling`: every minute they expire overdue
  requests and call failed listeners again, and with Razorpay they ask about pending payments every
  `poll-interval`. Several servers may run them at once. To run them from your own scheduler, set
  `qr-ivo.payments.scheduler-enabled: false` and call `QrIvoPaymentScheduler.expireAndRedeliver()` and
  `pollGateway()`.
- **Bad settings stop the app at startup**, naming the property: a missing secret (never its value), an expiry
  that isn't longer than `close-by`, or `payments.enabled` without `qr-ivo-payments`.

### The database store

`store: jdbc` keeps requests in two tables in your app's `DataSource`. qr-ivo never creates them itself: copy
`qr-ivo/schema-postgresql.sql`, `schema-mysql.sql` or `schema-h2.sql` from the starter jar into your Flyway or
Liquibase migrations. For an in-memory H2 demo, `spring.sql.init.schema-locations: classpath:qr-ivo/schema-h2.sql`
is enough. The PostgreSQL and MySQL files are tested on real PostgreSQL 17 and MySQL 8.4 servers
(`mvn verify -Pdb-it`, with Docker).

- Every store call uses **its own connection and transaction**, committed before any event is published, even
  inside your own `@Transactional` method. If your transaction rolls back later, the payment change stays.
- Only one `PENDING` request per order is possible, enforced by a unique index.
- Times are stored as milliseconds since 1970-01-01 UTC, so no time zone setting can shift them.

## Important limits

- **qr-ivo does not confirm payments.** A UPI QR code only *asks* the customer's app to pay.
  qr-ivo never learns whether the customer paid, cancelled, or paid a different amount
  (some apps let the customer edit it). **Never mark an order as paid because you showed a QR.**
  To confirm payments automatically, use a payment gateway (Razorpay, Cashfree, PayU, …) with
  webhooks, or reconcile against your bank statement using the `ref` / note.
- **Use a merchant UPI ID for business.** Some UPI apps limit, or show warnings for, link and QR
  payments to personal UPI IDs. A merchant (business) UPI ID from your bank or a provider avoids this.
- **Works with any UPI app.** The link follows the standard `upi://pay` format, so GPay, PhonePe,
  Paytm, BHIM and bank apps can all scan it. Per-app deep links are not used.
- **No money moves through qr-ivo.** Without the optional payments and Razorpay modules there is no
  gateway connection, no API key, no network call and no database: it works fully offline.

## Try the sample app

`qr-ivo-sample` is a one-page demo: enter an amount, get a QR code and a "Pay with UPI" button.

```bash
mvn -DskipTests package
QR_IVO_PAYEE_VPA=yourname@okhdfcbank QR_IVO_PAYEE_NAME="Your Name" \
  java -jar qr-ivo-sample/target/qr-ivo-sample-*.jar
```

It prints a `http://192.168.x.x:8080` address you can open on a phone on the same Wi-Fi.
Without the environment variables it uses a placeholder UPI ID and warns you not to pay it.

For two payees and a dropdown to switch between them, set these four variables instead:

```bash
QR_IVO_PAYEE_A_VPA=first@okhdfcbank  QR_IVO_PAYEE_A_NAME="First Payee" \
QR_IVO_PAYEE_B_VPA=second@okaxis     QR_IVO_PAYEE_B_NAME="Second Payee" \
  java -jar qr-ivo-sample/target/qr-ivo-sample-*.jar
```

The sample refuses amounts above ₹100.

### Demo checkout with a simulated payment

The "BuildKart" checkout shows the whole flow: place an order, wait, and see it turn `PAID`. Razorpay's
test-mode QR codes can't be scanned, so the sample can play Razorpay itself and send the app a correctly
signed webhook. You need no Razorpay account, phone, tunnel or money; the keys below are made up.

```bash
mvn clean package -DskipTests
export RAZORPAY_KEY_ID=rzp_test_madeup RAZORPAY_KEY_SECRET=madeup RAZORPAY_WEBHOOK_SECRET=any-test-secret
java -jar qr-ivo-sample/target/qr-ivo-sample-0.3.0-SNAPSHOT.jar \
  --spring.profiles.active=checkout,dev --sample.webhook-simulator.enabled=true
```

In Windows PowerShell:

```powershell
mvn clean package -DskipTests
$env:RAZORPAY_KEY_ID = "rzp_test_madeup"
$env:RAZORPAY_KEY_SECRET = "madeup"
$env:RAZORPAY_WEBHOOK_SECRET = "any-test-secret"
java -jar qr-ivo-sample/target/qr-ivo-sample-0.3.0-SNAPSHOT.jar "--spring.profiles.active=checkout,dev" "--sample.webhook-simulator.enabled=true"
```

Open <http://localhost:8080> on the same computer, press **Pay ₹1.00**, then **Customer pays the right amount**.
Within 3 seconds `PENDING` becomes **Paid ✓**. The other buttons send a wrong amount (needs review) and a forged
signature (refused, nothing changes).

The simulator marks orders as paid without money, so it is off by default, needs the profile `dev` **and** its own
property, and only answers requests from the same computer. The app refuses to start if it is on with a `prod` or
`production` profile, or with a key that doesn't start with `rzp_test_`. Don't copy it into a real app.

### Check your Razorpay test keys

This checks qr-ivo against Razorpay's real API in test mode. It creates a single-use ₹1 QR code through qr-ivo,
fetches it, compares the fields, and closes it. No money moves. In Windows PowerShell:

```powershell
mvn clean package -DskipTests
$env:RAZORPAY_KEY_ID = Read-Host "Test key ID"
$env:RAZORPAY_KEY_SECRET = [System.Net.NetworkCredential]::new("", (Read-Host "Test key secret" -AsSecureString)).Password
java -jar qr-ivo-sample/target/qr-ivo-sample-0.3.0-SNAPSHOT.jar razorpay-check
Remove-Item Env:RAZORPAY_KEY_ID, Env:RAZORPAY_KEY_SECRET
```

In bash:

```bash
mvn clean package -DskipTests
read -rp "Test key ID: " RAZORPAY_KEY_ID && read -rsp "Test key secret: " RAZORPAY_KEY_SECRET && echo
export RAZORPAY_KEY_ID RAZORPAY_KEY_SECRET
java -jar qr-ivo-sample/target/qr-ivo-sample-0.3.0-SNAPSHOT.jar razorpay-check
unset RAZORPAY_KEY_ID RAZORPAY_KEY_SECRET
```

- The last line says `RESULT: OK`, or how many lines marked `FAIL` to look at. The keys and your Razorpay UPI ID are
  never printed. Keys that don't start with `rzp_test_` are refused before anything is sent.
- Razorpay turns on QR codes on request only. If creating fails although the keys are right, ask their support to
  activate QR Codes, and `qr_image_content` if qr-ivo should draw the QR code itself.
- **Test payment:** add `--try-test-payment` after `razorpay-check` to try Razorpay's
  [BharatQR test route](https://razorpay.com/docs/payments/payment-methods/bharatqr/testing) before closing. Razorpay
  documents it for BharatQR codes only, so it may refuse this one; that isn't counted as a failure.

## Upgrading from 0.1.0

Change the version to `0.2.0`. Your configuration and code keep working, and the same input gives exactly the
same links. Worth knowing:

- **Deprecated properties:** move `qr-ivo.max-amount` and `qr-ivo.note-max-length` under `qr-ivo.limits`. The old
  ones still work, and your IDE will point them out.
- **New in requests:** the endpoints now accept `?payee=<id>`. With only `payee-vpa` configured, the only known
  ID is `default`. If you add payees that shouldn't be public, set `qr-ivo.web.allowed-payees`.
- **Record patterns:** `UpiPayment` and `UpiValidator.Limits` have more components. The old constructors still
  work, but patterns like `case UpiPayment(var vpa, …)` need updating.
- **Custom endpoints:** if you subclass `QrIvoController`, override the new `qr` and `link` methods that take a
  `payee`; overriding the old ones no longer affects requests.
- **Signing is off** unless you configure a key.

The full list is in the [changelog](CHANGELOG.md).

## Roadmap

- **0.3.0:** optional payment tracking: payment status, Razorpay QR codes and webhooks, and matching bank
  statements, so an app can confirm payments from a trusted source
- **Later:** logo in the middle of the QR, custom colours, Base64 data-URL helper, Thymeleaf helper,
  app-specific links (GPay / PhonePe), printable "Scan & Pay" poster

## License

[Apache License 2.0](LICENSE)
