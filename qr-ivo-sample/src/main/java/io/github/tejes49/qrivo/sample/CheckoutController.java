package io.github.tejes49.qrivo.sample;

import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.razorpay.RazorpayException;
import io.github.tejes49.qrivo.razorpay.RazorpayGateway;
import io.github.tejes49.qrivo.spring.QrIvoProperties;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The demo checkout behind {@code checkout.html}. The browser only says "place the order": the price and the
 * payee are decided here, never by the request.
 */
@RestController
@Profile(DemoShop.CHECKOUT)
class CheckoutController {

    record CartLine(String name, int quantity, String price) {
    }

    /** {@code simulator}: the page then shows the simulator's buttons instead of a QR code. */
    record Cart(List<CartLine> items, String total, boolean simulator) {
    }

    record PlacedOrder(String orderId, String paymentId, String total) {
    }

    private static final Logger log = LoggerFactory.getLogger(CheckoutController.class);

    private final DemoShop shop;
    private final PaymentService payments;
    private final RazorpayGateway razorpay;
    private final String payeeId;
    private final boolean simulator;

    CheckoutController(DemoShop shop, PaymentService payments, RazorpayGateway razorpay, QrIvoProperties properties,
                       ObjectProvider<WebhookSimulator> simulator) {
        this.shop = shop;
        this.payments = payments;
        this.razorpay = razorpay;
        this.payeeId = properties.getDefaultPayee() != null ? properties.getDefaultPayee() : "default";
        this.simulator = simulator.getIfAvailable() != null;
    }

    /** With Razorpay on, the plain QR page has no endpoints to call, so the checkout is the home page. */
    @GetMapping("/")
    ResponseEntity<Void> home() {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/checkout.html")).build();
    }

    @GetMapping("/checkout/cart")
    Cart cart() {
        return new Cart(shop.cart().stream()
                .map(item -> new CartLine(item.name(), item.quantity(), item.price().toPlainString())).toList(),
                shop.total().toPlainString(), simulator);
    }

    /** Places the order and starts its payment. */
    @PostMapping("/checkout/orders")
    ResponseEntity<?> placeOrder() {
        DemoShop.Order order = shop.placeOrder();
        PaymentRequest request = payments.create(order.id(), order.total(), payeeId, "Order " + order.id()).request();
        if (!simulator) {       // the simulator needs no QR code, so Razorpay is never called
            try {
                razorpay.createQr(request);
            } catch (RazorpayException e) {
                log.warn("No Razorpay QR code for order {}: {}", order.id(), e.getMessage());
                payments.cancel(request.id());
                return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                        .body(Map.of("error", "Razorpay could not make a QR code. The app's log says why."));
            }
        }
        return ResponseEntity.ok(new PlacedOrder(order.id(), request.id(), order.total().toPlainString()));
    }
}
