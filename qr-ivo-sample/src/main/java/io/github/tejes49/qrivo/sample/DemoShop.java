package io.github.tejes49.qrivo.sample;

import io.github.tejes49.qrivo.spring.payments.QrIvoPaymentNeedsReviewEvent;
import io.github.tejes49.qrivo.spring.payments.QrIvoPaymentPaidEvent;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The "BuildKart" demo shop: one fixed cart, and orders kept in memory. It stands for your app's own
 * price list and order table.
 */
@Component
@Profile(DemoShop.CHECKOUT)
class DemoShop {

    /** The profile in {@code application.yml} that turns on payments and Razorpay. */
    static final String CHECKOUT = "checkout";

    /** What happened to an order. */
    enum OrderStatus { WAITING_FOR_PAYMENT, PAID, CHECK_PAYMENT }

    record Item(String name, int quantity, BigDecimal price) {
    }

    record Order(String id, BigDecimal total) {
    }

    private static final Logger log = LoggerFactory.getLogger(DemoShop.class);

    /** Demo prices: the total is ₹1, so a later test with real money stays cheap. */
    private static final List<Item> CART = List.of(new Item("Cement bag, 50 kg", 2, new BigDecimal("0.50")));

    private final AtomicInteger lastOrder = new AtomicInteger(1000);
    private final Map<String, OrderStatus> orders = new ConcurrentHashMap<>();

    List<Item> cart() {
        return CART;
    }

    BigDecimal total() {
        return CART.stream().map(item -> item.price().multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    Order placeOrder() {
        String id = "BK-" + lastOrder.incrementAndGet();
        orders.put(id, OrderStatus.WAITING_FOR_PAYMENT);
        return new Order(id, total());
    }

    OrderStatus status(String orderId) {
        return orders.get(orderId);
    }

    /** qr-ivo may call this more than once for a payment, so it must be safe to repeat. */
    @EventListener
    void paid(QrIvoPaymentPaidEvent event) {
        String orderId = event.payment().orderId();
        if (orders.put(orderId, OrderStatus.PAID) != OrderStatus.PAID) {
            log.info("Order {} is PAID: pack the cement", orderId);
        }
    }

    /** A wrong amount, a late payment or a second payment: a person has to look at it. */
    @EventListener
    void needsReview(QrIvoPaymentNeedsReviewEvent event) {
        String orderId = event.payment().orderId();
        orders.computeIfPresent(orderId, (id, old) -> old == OrderStatus.PAID ? old : OrderStatus.CHECK_PAYMENT);
        log.warn("Order {}: check its payment, the status is {}", orderId, event.payment().status());
    }
}
