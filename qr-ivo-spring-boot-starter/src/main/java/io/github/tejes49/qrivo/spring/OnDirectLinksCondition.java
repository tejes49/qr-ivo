package io.github.tejes49.qrivo.spring;

import org.springframework.boot.autoconfigure.condition.ConditionMessage;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.BindResult;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches if {@code qr-ivo.web.direct-links.enabled} is {@code true}. If it isn't set, matches unless
 * Razorpay is enabled: Razorpay never hears of payments made through a direct link.
 */
class OnDirectLinksCondition extends SpringBootCondition {

    private static final String DIRECT_LINKS = "qr-ivo.web.direct-links.enabled";
    private static final String RAZORPAY = "qr-ivo.razorpay.enabled";

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        ConditionMessage.Builder message = ConditionMessage.forCondition("qr-ivo direct links");
        Binder binder = Binder.get(context.getEnvironment());
        BindResult<Boolean> directLinks = binder.bind(DIRECT_LINKS, Boolean.class);
        if (directLinks.isBound()) {
            return new ConditionOutcome(directLinks.get(), message.because(DIRECT_LINKS + " is " + directLinks.get()));
        }
        boolean razorpay = binder.bind(RAZORPAY, Boolean.class).orElse(false);
        return new ConditionOutcome(!razorpay, message.because(DIRECT_LINKS + " is not set and Razorpay is "
                + (razorpay ? "on" : "off")));
    }
}
