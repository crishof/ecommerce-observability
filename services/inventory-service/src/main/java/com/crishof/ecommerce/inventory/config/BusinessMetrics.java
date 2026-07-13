package com.crishof.ecommerce.inventory.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Métricas de dominio de inventory-service, expuestas en /actuator/prometheus.
 *
 * <ul>
 *   <li>{@code stock_reservations_succeeded_total} — counter de reservas creadas</li>
 *   <li>{@code stock_reservations_failed_total}    — counter de reservas rechazadas</li>
 *   <li>{@code stock_reservations_released_total}  — counter de reservas liberadas
 *       por compensación (OrderCancelled)</li>
 * </ul>
 */
@Component
public class BusinessMetrics {

    private final Counter reservationsSucceeded;
    private final Counter reservationsFailed;
    private final Counter reservationsReleased;

    public BusinessMetrics(MeterRegistry registry) {
        this.reservationsSucceeded = Counter.builder("stock.reservations.succeeded")
                .description("Total de reservas de stock exitosas")
                .register(registry);

        this.reservationsFailed = Counter.builder("stock.reservations.failed")
                .description("Total de reservas de stock rechazadas")
                .register(registry);

        this.reservationsReleased = Counter.builder("stock.reservations.released")
                .description("Total de reservas liberadas por compensación")
                .register(registry);
    }

    public void incrementReservationsSucceeded() {
        reservationsSucceeded.increment();
    }

    public void incrementReservationsFailed() {
        reservationsFailed.increment();
    }

    public void incrementReservationsReleased() {
        reservationsReleased.increment();
    }
}
