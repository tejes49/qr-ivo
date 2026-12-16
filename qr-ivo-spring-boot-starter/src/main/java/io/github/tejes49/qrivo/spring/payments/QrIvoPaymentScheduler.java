package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentStore;
import org.springframework.context.SmartLifecycle;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs qr-ivo's background jobs on its own thread, without {@code @EnableScheduling}, so the app's own
 * scheduling is not changed:
 *
 * <ul>
 *   <li>every minute, {@link #expireAndRedeliver()}: expires overdue requests (asking the gateway one last
 *       time first, and closing their QR codes after) and calls failed listeners again;</li>
 *   <li>with a gateway, every poll interval, {@link #pollGateway()}: asks the gateway about every
 *       {@code PENDING} request with a QR code, in case a webhook was missed.</li>
 * </ul>
 *
 * <p>Several servers may run the jobs at the same time: every change is compare-and-set. With
 * {@code qr-ivo.payments.scheduler-enabled=false} nothing runs; call the two methods from your own
 * scheduler then. Thread-safe.
 */
public final class QrIvoPaymentScheduler implements SmartLifecycle {

    /** How often {@link #expireAndRedeliver()} runs. */
    public static final Duration EXPIRY_INTERVAL = Duration.ofMinutes(1);

    private static final System.Logger LOG = System.getLogger(QrIvoPaymentScheduler.class.getName());

    private final PaymentService payments;
    private final PaymentStore store;
    private final QrIvoPaymentGateway gateway;
    private final Clock clock;
    private final Duration pollInterval;
    private final boolean autoStartup;
    private ScheduledExecutorService executor; // guarded by this

    /**
     * Creates the scheduler.
     *
     * @param payments     the payment service
     * @param store        the store that {@code payments} uses
     * @param gateway      the gateway, or {@code null} if there is none
     * @param clock        the clock
     * @param pollInterval how often to ask the gateway; ignored without one
     * @param autoStartup  whether the jobs start with the application
     */
    public QrIvoPaymentScheduler(PaymentService payments, PaymentStore store, QrIvoPaymentGateway gateway,
                                 Clock clock, Duration pollInterval, boolean autoStartup) {
        this.payments = Objects.requireNonNull(payments, "payments");
        this.store = Objects.requireNonNull(store, "store");
        this.gateway = gateway;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.pollInterval = Objects.requireNonNull(pollInterval, "pollInterval");
        this.autoStartup = autoStartup;
    }

    /**
     * Expires overdue requests and calls failed listeners again. With a gateway, it first asks about each
     * overdue request that has a QR code, so a payment whose webhook was missed is recorded (for review, as
     * it is found late) instead of lost, and it closes the QR codes of the requests it expired. One failure
     * doesn't stop the rest. {@link #pollGateway()} finds such payments in time, as {@code PAID}.
     */
    public void expireAndRedeliver() {
        Instant now = clock.instant();
        if (gateway != null) {
            for (PaymentRequest overdue : safely("find overdue payments", () -> store.findPendingExpiredBefore(now))) {
                if (overdue.gatewayQr() != null) {
                    run("check payment " + overdue.id() + " before it expires", () -> gateway.checkPayments(overdue));
                }
            }
        }
        List<PaymentRequest> expired = safely("expire overdue payments", () -> payments.expireOverdue(now));
        if (gateway != null) {
            for (PaymentRequest request : expired) {
                if (request.gatewayQr() != null) {
                    run("close the QR code of payment " + request.id(), () -> gateway.closeQr(request));
                }
            }
        }
        run("call payment listeners again", () -> payments.redeliverPending(now));
    }

    /** Asks the gateway about every {@code PENDING} request with a QR code. Does nothing without a gateway. */
    public void pollGateway() {
        if (gateway == null) {
            return;
        }
        for (PaymentRequest pending : safely("find pending payments", store::findPendingWithGatewayQr)) {
            run("check payment " + pending.id(), () -> gateway.checkPayments(pending));
        }
    }

    private static List<PaymentRequest> safely(String what, java.util.function.Supplier<List<PaymentRequest>> step) {
        try {
            return step.get();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "qr-ivo could not " + what + "; trying again later", e);
            return List.of();
        }
    }

    private static void run(String what, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "qr-ivo could not " + what + "; trying again later", e);
        }
    }

    @Override
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "qr-ivo-payments");
            thread.setDaemon(true);
            return thread;
        });
        long expiry = EXPIRY_INTERVAL.toMillis();
        executor.scheduleWithFixedDelay(this::expireAndRedeliver, expiry, expiry, TimeUnit.MILLISECONDS);
        if (gateway != null) {
            long poll = pollInterval.toMillis();
            executor.scheduleWithFixedDelay(this::pollGateway, poll, poll, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public synchronized void stop() {
        if (executor == null) {
            return;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        executor = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return executor != null;
    }

    @Override
    public boolean isAutoStartup() {
        return autoStartup;
    }
}
