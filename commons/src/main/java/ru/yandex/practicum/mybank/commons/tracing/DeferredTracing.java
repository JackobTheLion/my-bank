package ru.yandex.practicum.mybank.commons.tracing;

public interface DeferredTracing {
    String currentTraceparent();

    void run(String name, String traceparent, Runnable task);
}
