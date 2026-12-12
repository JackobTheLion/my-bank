package ru.yandex.practicum.mybank.commons.tracing;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class DeferredTracingConfiguration {

    @Bean
    public DeferredTracing deferredTracing(Tracer tracer, Propagator propagator) {
        return new DeferredTracingImpl(tracer, propagator);
    }
}
