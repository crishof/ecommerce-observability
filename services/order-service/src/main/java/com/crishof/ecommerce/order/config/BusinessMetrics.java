package com.crishof.ecommerce.order.config;

import com.crishof.ecommerce.order.repository.OrderRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Métricas de dominio de order-service, expuestas en /actuator/prometheus.
 *
 * <ul>
 *   <li>{@code orders_created_total}     — counter, incrementado en placeOrder()</li>
 *   <li>{@code orders_confirmed_total}   — counter, incrementado al pasar a PAID</li>
 *   <li>{@code orders_cancelled_total}   — counter, incrementado al pasar a CANCELLED</li>
 *   <li>{@code orders_by_status}         — gauge por status, leído del repositorio</li>
 *   <li>{@code saga_completion_duration_seconds} — histograma con percentiles,
 *       medido desde POST /api/orders hasta el status final (success/failure)</li>
 * </ul>
 *
 * La duración de la saga se mide con un {@link Timer.Sample} por orderId. El
 * sample se abre en {@link #orderCreated(String)} y se cierra en
 * {@link #orderConfirmed(String)} / {@link #orderCancelled(String)}, que se
 * disparan desde el consumer cuando llega el evento terminal (choreography).
 */
@Component
public class BusinessMetrics {

    private final MeterRegistry registry;
    private final Counter ordersCreated;
    private final Counter ordersConfirmed;
    private final Counter ordersCancelled;

    /** Samples abiertos por orderId hasta que la saga termina. */
    private final ConcurrentHashMap<String, Timer.Sample> sagaSamples = new ConcurrentHashMap<>();

    public BusinessMetrics(MeterRegistry registry, OrderRepository orderRepository) {
        this.registry = registry;

        // Nota: se usa "orders.placed" y no "orders.created" porque el cliente
        // Prometheus reserva el sufijo _created (timestamp OpenMetrics) y lo
        // eliminaría, degradando el nombre a orders_total.
        this.ordersCreated = Counter.builder("orders.placed")
                .description("Total de pedidos creados")
                .register(registry);

        this.ordersConfirmed = Counter.builder("orders.confirmed")
                .description("Total de pedidos confirmados (PAID)")
                .register(registry);

        this.ordersCancelled = Counter.builder("orders.cancelled")
                .description("Total de pedidos cancelados")
                .register(registry);

        // Gauges: número de pedidos por status (consultado en cada scrape)
        for (String status : new String[]{"PENDING", "STOCK_RESERVED", "PAID", "CANCELLED"}) {
            Gauge.builder("orders.by.status", () -> orderRepository.countByStatus(status))
                    .description("Número de pedidos por status")
                    .tag("status", status)
                    .register(registry);
        }
    }

    /** Inicio de la saga: incrementa el counter y arranca el timer del pedido. */
    public void orderCreated(String orderId) {
        ordersCreated.increment();
        sagaSamples.put(orderId, Timer.start(registry));
    }

    /** Fin exitoso de la saga (order → PAID). */
    public void orderConfirmed(String orderId) {
        ordersConfirmed.increment();
        stopSaga(orderId, "success");
    }

    /** Fin con compensación de la saga (order → CANCELLED). */
    public void orderCancelled(String orderId) {
        ordersCancelled.increment();
        stopSaga(orderId, "failure");
    }

    private void stopSaga(String orderId, String outcome) {
        Timer.Sample sample = sagaSamples.remove(orderId);
        if (sample != null) {
            sample.stop(Timer.builder("saga.completion.duration")
                    .description("Duración desde POST /api/orders hasta el status final")
                    .tag("outcome", outcome)
                    .publishPercentileHistogram()
                    .publishPercentiles(0.5, 0.95, 0.99)
                    .register(registry));
        }
    }
}
