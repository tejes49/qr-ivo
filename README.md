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

<!-- TODO: add a screenshot of the sample app here (docs/sample.png) after the real-phone test. -->

## Quick start

**1. Add the dependency** (Java 17+; tested with Spring Boot 3.5.16 and 4.2.0):

```xml
<dependency>
    <groupId>io.github.tejes49</groupId>
    <artifactId>qr-ivo-spring-boot-starter</artifactId>
    <version>0.1.0</version>
</dependency>
```

Gradle: `implementation("io.github.tejes49:qr-ivo-spring-boot-starter:0.1.0")`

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

If `qr-ivo.payee-vpa` is not set at all, qr-ivo does nothing and creates no beans.

## REST endpoints

Added automatically in servlet (Spring MVC) apps. Turn them off with `qr-ivo.web.enabled: false`.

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

- **There is no payee parameter.** The payee always comes from your config, so nobody can use
  your server to make QR codes that pay someone else. A `?pa=…` in the request is ignored.
- Responses carry `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`.
- Requested sizes are capped (`qr-ivo.web.max-size`) and absurd amounts are rejected before any work is done.
- The 400 handler applies **only** to qr-ivo's own endpoints; your app's error handling is untouched.

Want different endpoints? Define your own `QrIvoController` bean and qr-ivo's backs off.

## Plain Java usage (without Spring)

Use `qr-ivo-core` directly. Its only dependency is ZXing core.

```xml
<dependency>
    <groupId>io.github.tejes49</groupId>
    <artifactId>qr-ivo-core</artifactId>
    <version>0.1.0</version>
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

## Signed links (from 0.2.0)

Some merchant setups need links with a `sign` parameter. qr-ivo can add it using your RSA private key
(`SHA256withRSA` over the whole link, Base64, always the last parameter).

> [!IMPORTANT]
> **Signing only helps if this key is registered with NPCI through your PSP or bank. qr-ivo does not issue keys.**

> [!WARNING]
> Only enable signing with a key your PSP or bank has registered with NPCI.
> A signature from an unregistered key can make UPI apps warn about or block the payment,
> which is worse than an unsigned link. Signing is off by default.

```yaml
qr-ivo:
  mode: "05"            # required for signing; keep the quotes
  org-id: "123456"      # required for signing; from your PSP or bank
  signing:
    private-key-location: file:/etc/keys/upi.pem   # unencrypted PKCS#8 PEM
```

Every link and QR code is then signed. If the key can't be read, or `mode` or `org-id` is missing, the app
fails at startup. Keep the key file out of your repository and readable only by the app.

Signed links also need a **transaction ref**. Use `qrIvo.payment()...transactionRef("ORD123").build()`
instead of `qrIvo.link(amount, note)`, and always pass `ref` to the endpoints. Without it you get a
`QrIvoException` (`400` from the endpoints).

If the key lives in a key store or HSM, define your own `UpiLinkSigner` bean; it replaces the key file.
In plain Java, use `UpiLinkBuilder.build(payment, new RsaUpiLinkSigner(privateKey))`
with `mode`, `orgId` and `transactionRef` set on the payment.

A signature makes the QR code denser, so use a larger `size` if phones struggle to scan it.

## All configuration options

| Property | Default | Description |
|---|---|---|
| `qr-ivo.payee-vpa` | — | **Required.** Your UPI ID, e.g. `shop@okaxis`. Without it qr-ivo stays off. |
| `qr-ivo.payee-name` | — | **Required.** Name shown to the customer (max 99 characters, a conservative default). |
| `qr-ivo.merchant-code` | — | 4-digit merchant category code. Merchant UPI accounts only. |
| `qr-ivo.max-amount` | no limit | Largest amount per payment, e.g. `100000.00`. |
| `qr-ivo.note-max-length` | `50` | Longest note allowed, in characters. A conservative default; raise or lower it to suit your UPI apps. |
| `qr-ivo.mode` | — | 2-digit UPI mode added to every link, e.g. `"05"`. Required for signing; makes `ref` required. From 0.2.0. |
| `qr-ivo.org-id` | — | 6-digit organisation ID added to every link. Required for signing; makes `ref` required. From 0.2.0. |
| `qr-ivo.signing.private-key-location` | — | RSA private key (unencrypted PKCS#8 PEM) that signs links. From 0.2.0; see [Signed links](#signed-links-from-020). |
| `qr-ivo.qr.size` | `300` | QR width and height in pixels (100–1000). |
| `qr-ivo.qr.margin` | `2` | Quiet zone around the code, in modules (0–20). |
| `qr-ivo.qr.error-correction` | `M` | `L`, `M`, `Q` or `H`. Higher survives more damage but is denser. |
| `qr-ivo.web.enabled` | `true` | Expose the REST endpoints. |
| `qr-ivo.web.base-path` | `/qr-ivo` | Base path of the endpoints. |
| `qr-ivo.web.max-size` | `1000` | Largest `size` a request may ask for (100–1000). |

IntelliJ and VS Code auto-complete these in `application.yml`.

### Validation limits

The length limits are **conservative defaults**, not numbers quoted from NPCI's UPI linking
specification. They were chosen to work in common UPI apps and were checked with real ₹1
payments in GPay and PhonePe. UPI apps may still shorten a long name or note on screen.

| Field | Rule | Configurable? |
|---|---|---|
| UPI ID (`pa`) | `name@bank`: 2–256 of `a-z A-Z 0-9 . _ -`, then `@`, then 2–64 letters/digits | No |
| Payee name (`pn`) | Not blank, max **99** characters | No |
| Note (`tn`) | Max **50** characters by default | **Yes**: `qr-ivo.note-max-length` (or `Limits.withNoteMaxLength` in plain Java) |
| Transaction ref (`tr`) | Max **35** characters: letters, digits, `-`, `_` | No |
| Merchant code (`mc`) | Exactly 4 digits | No |
| Amount (`am`) | > 0, at most 2 decimal places, at most `qr-ivo.max-amount` if set, and never above ₹99,999,999.99 (a hard cap that rejects absurd input) | `max-amount` only |

Lengths count Unicode code points, not UTF-8 bytes, so Hindi or Tamil text isn't counted three times over.
Each QR module gets at least 2 pixels, so a very long name or note needs a bigger `size`;
the error message tells you the minimum.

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
- **No money moves through qr-ivo.** No bank or gateway connection, no API keys, no network calls,
  no database. It works fully offline.

## Try the sample app

`qr-ivo-sample` is a one-page demo: enter an amount, get a QR code and a "Pay with UPI" button.

```bash
mvn -DskipTests package
QR_IVO_PAYEE_VPA=yourname@okhdfcbank QR_IVO_PAYEE_NAME="Your Name" \
  java -jar qr-ivo-sample/target/qr-ivo-sample-*.jar
```

It prints a `http://192.168.x.x:8080` address you can open on a phone on the same Wi-Fi.
Without the environment variables it uses a placeholder UPI ID and warns you not to pay it.

## Roadmap

- **0.2.0:** logo in the middle of the QR, custom colours, Base64 data-URL helper (`data:image/png;base64,...`)
- **0.3.0:** Thymeleaf helper, e.g. `<img th:src="${#qrivo.qr(499)}">`
- **0.4.0:** optional app-specific links (GPay / PhonePe), after testing on real phones
- **Later:** printable "Scan & Pay" poster (PDF) with shop name and QR

## License

[Apache License 2.0](LICENSE)
