package com.crishof.ecommerce.payment.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

/**
 * Métricas de dominio de payment-service, expuestas en /actuator/prometheus.
 *
 * <ul>
 *   <li>{@code payments_succeeded_total} — counter de cobros exitosos</li>
 *   <li>{@code payments_failed_total}    — counter de cobros rechazados</li>
 *   <li>{@code payments_processing_duration_seconds} — histograma de latencia
 *       del procesamiento de pago (incluye la latencia simulada del gateway)</li>
 * </ul>
 */
@Component
public class BusinessMetrics {

    private final MeterRegistry registry;
    private final Counter paymentsSucceeded;
    private final Counter paymentsFailed;
    private final Timer paymentProcessingTimer;

    public BusinessMetrics(MeterRegistry registry) {
        this.registry = registry;

        this.paymentsSucceeded = Counter.builder("payments.succeeded")
                .description("Total de pagos exitosos")
                .register(registry);

        this.paymentsFailed = Counter.builder("payments.failed")
                .description("Total de pagos fallidos")
                .register(registry);

        this.paymentProcessingTimer = Timer.builder("payments.processing.duration")
                .description("Latencia del procesamiento de pago")
                .publishPercentileHistogram()
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
    }

    public void incrementPaymentsSucceeded() {
        paymentsSucceeded.increment();
    }

    public void incrementPaymentsFailed() {
        paymentsFailed.increment();
    }

    /** Abre un sample para medir la duración del procesamiento de un cobro. */
    public Timer.Sample startProcessingTimer() {
        return Timer.start(registry);
    }

    /** Cierra el sample registrando la latencia con el resultado como etiqueta. */
    public void recordProcessing(Timer.Sample sample, String outcome) {
        sample.stop(Timer.builder("payments.processing.duration")
                .description("Latencia del procesamiento de pago")
                .tag("outcome", outcome)
                .publishPercentileHistogram()
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry));
    }
}
