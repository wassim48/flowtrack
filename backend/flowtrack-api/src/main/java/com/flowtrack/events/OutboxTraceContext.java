package com.flowtrack.events;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;

import java.util.List;

/** Carries the request trace across the durable, asynchronous outbox boundary. */
public final class OutboxTraceContext {
    private static final String TRACE_PARENT = "traceparent";

    private static final TextMapGetter<String> GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(String carrier) {
            return List.of(TRACE_PARENT);
        }

        @Override
        public String get(String carrier, String key) {
            return TRACE_PARENT.equals(key) ? carrier : null;
        }
    };

    private OutboxTraceContext() {}

    public static String capture() {
        var span = Span.current().getSpanContext();
        if (!span.isValid()) return null;
        return "00-%s-%s-%s".formatted(span.getTraceId(), span.getSpanId(), span.getTraceFlags().asHex());
    }

    static Scope restore(String traceParent) {
        if (traceParent == null) return Scope.noop();
        return W3CTraceContextPropagator.getInstance()
                .extract(Context.current(), traceParent, GETTER)
                .makeCurrent();
    }
}
