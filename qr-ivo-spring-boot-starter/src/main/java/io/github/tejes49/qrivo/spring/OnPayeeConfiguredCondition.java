package io.github.tejes49.qrivo.spring;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionMessage;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches if {@code qr-ivo.payee-vpa}, {@code qr-ivo.default-payee} or {@code qr-ivo.payees.*} is set. */
class OnPayeeConfiguredCondition extends SpringBootCondition {

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        ConditionMessage.Builder message = ConditionMessage.forCondition("qr-ivo payee");
        Environment environment = context.getEnvironment();
        for (String name : List.of("qr-ivo.payee-vpa", "qr-ivo.default-payee")) {
            // "false" turns it off, as with @ConditionalOnProperty in 0.1.0
            if (environment.containsProperty(name) && !"false".equalsIgnoreCase(environment.getProperty(name))) {
                return ConditionOutcome.match(message.because("found " + name));
            }
        }
        if (Binder.get(environment).bind("qr-ivo.payees", Bindable.mapOf(String.class, Object.class)).isBound()) {
            return ConditionOutcome.match(message.because("found qr-ivo.payees"));
        }
        return ConditionOutcome.noMatch(message.because("no payee is configured"));
    }
}
