# Changelog

All notable changes to qr-ivo. Versions follow [Semantic Versioning](https://semver.org/); while the
version starts with `0.`, public 0.1.0 APIs and properties are deprecated rather than removed.

## 0.3.0 (unreleased)

## 0.2.0 (2026-12-15)

Merchant links, configurable limits, signed links and several payees. Configuration from 0.1.0 keeps
working and produces exactly the same links. See
[Upgrading from 0.1.0](README.md#upgrading-from-010).

### Added

- **Link params:** `tid`, `url`, `mam`, `mode`, `purpose`, `orgid`, `mid`, `msid` and `mtid`, as new
  fields on `UpiPayment`. Setting `mode`, `orgid`, `mid`, `msid` or `mtid` makes a transaction ref required.
- **Configurable limits:** every length limit can be changed, with the profiles `strict`, `default` and
  `lenient` (`qr-ivo.limits.*`, `UpiValidator.Limits`). The ₹99,999,999.99 cap can't be turned off.
- **Signed links:** `UpiLinkSigner`, `RsaUpiLinkSigner`, `UpiLinkBuilder.build(payment, signer)` and
  `qr-ivo.signing.private-key-location`. Off by default. Only use a key your PSP or bank has registered
  with NPCI.
- **Several payees:** `qr-ivo.payees.*`, `qr-ivo.default-payee`, `QrIvo.forPayee(id)` and
  `QrIvo.findPayee(id)`. Replace the lookup with your own `PayeeRegistry` bean.
- **Endpoints:** a `payee` parameter that takes a known payee's ID, never a UPI ID, and
  `qr-ivo.web.allowed-payees`. An unknown ID returns `404`.
- `qr-ivo.mode` and `qr-ivo.org-id` for the default payee.
- The sample app can show two payees with a dropdown.

### Changed

- `UpiPayment` has 15 components instead of 6. The 6-argument constructor still works, but record
  deconstruction patterns such as `case UpiPayment(var vpa, ...)` need the new components.
- `UpiValidator.Limits` has 7 components instead of 2. The same applies: the 2-argument constructor still
  works, deconstruction patterns need updating.
- In `QrIvoController`, requests are now handled by new `qr` and `link` methods with a `payee` argument.
  The old methods still work when called directly, but a subclass that overrides them no longer
  intercepts requests.

### Fixed

- Some QR codes (up to a few percent, mostly long links) could not be found by some scanners, because part of the data
  looked like a corner marker. Every code is now read back before it is returned, and redrawn with another
  standard mask pattern if needed. Such a link gets a different image than in 0.1.0; the link is unchanged.

### Deprecated

- `qr-ivo.max-amount`: use `qr-ivo.limits.max-amount`.
- `qr-ivo.note-max-length`: use `qr-ivo.limits.note-max-length`.

## 0.1.0 (2026-12-07)

First release.

### Added

- `qr-ivo-core`: validated `upi://pay` links (`UpiPayment`, `UpiLinkBuilder`, `UpiValidator`) and QR codes
  as PNG or SVG (`UpiQrGenerator`), in plain Java with ZXing as the only dependency.
- `qr-ivo-spring-boot-starter`: the `QrIvo` bean, configured with `qr-ivo.*` and checked at startup.
- REST endpoints `GET /qr-ivo/qr` and `GET /qr-ivo/link`.
- Tested with Spring Boot 3.5 and 4.2 on Java 17+.
