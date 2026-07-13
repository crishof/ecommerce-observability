package com.crishof.ecommerce.notification.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Métricas de dominio de notification-service, expuestas en /actuator/prometheus.
 *
 * <p>{@code notifications_sent_total} — counter con la etiqueta {@code type}
 * ({@code ORDER_CONFIRMED} / {@code ORDER_CANCELLED}).
 */
@Component
public class BusinessMetrics {

    private final MeterRegistry registry;

    public BusinessMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void incrementNotificationSent(String type) {
        Counter.builder("notifications.sent")
                .description("Total de notificaciones enviadas por tipo")
                .tag("type", type)
                .register(registry)
                .increment();
    }
}
