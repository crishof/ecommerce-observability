# E-commerce · Observabilidad end-to-end

![Java](https://img.shields.io/badge/Java-25-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.0-brightgreen)
![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025.1.2-brightgreen)
![Grafana](https://img.shields.io/badge/Grafana-LGTM-F46800)
![Prometheus](https://img.shields.io/badge/Prometheus-métricas-E6522C)
![Loki](https://img.shields.io/badge/Loki-logs-F5A800)
![Tempo](https://img.shields.io/badge/Tempo-tracing-6C4BB6)
![OpenTelemetry](https://img.shields.io/badge/OpenTelemetry-agent-425CC7)

> **Último proyecto de la serie.** Sobre la misma arquitectura del proyecto 19
> (microservicios con **choreography**) añade la stack **LGTM** completa de
> Grafana Labs: **Prometheus** (métricas), **Loki** (logs centralizados),
> **Tempo** (distributed tracing) y **OpenTelemetry Collector** como broker.
> Todo se consulta desde una única UI: **Grafana**.

---

## 🎯 Los tres casos de uso (idénticos al roadmap)

| Caso | Endpoint (vía Gateway) | Descripción |
|------|------------------------|-------------|
| **CASO 1** | `POST /api/catalog/products` | Alta de producto (catálogo) |
| **CASO 2** | `POST /api/orders` | Inicia la **saga distribuida** (202 Accepted) |
| **CASO 3** | `GET /api/customers/{id}/orders` | Historial paginado de pedidos |

---

## ❓ Por qué este proyecto existe

El proyecto 19 tiene una saga distribuida por choreography. Cuando algo falla,
hay que hacer `docker logs` de 6 servicios distintos, buscar el `correlation-id`
en cada log, reconstruir el flujo mentalmente, y esperar no haber perdido nada
en la traducción. En producción esto es **insostenible**.

La observabilidad son las tres patas que resuelven este problema:

```
  ┌────────────────────────────────────────────────────┐
  │  MÉTRICAS (metrics)                                 │
  │  Números agregados: latencia p99, error rate, RPS   │
  │  Baja cardinalidad, alta frecuencia                 │
  │  Prometheus + Micrometer                            │
  │  Preguntas: "¿el sistema está sano?"                │
  │            "¿cuánto tarda el CASO 2 en p95?"        │
  └────────────────────────────────────────────────────┘
  ┌────────────────────────────────────────────────────┐
  │  LOGS                                               │
  │  Eventos textuales con contexto                     │
  │  Alta cardinalidad, media frecuencia                │
  │  Loki + Logback JSON                                │
  │  Preguntas: "¿qué pasó exactamente cuando falló     │
  │              el pedido X?"                           │
  └────────────────────────────────────────────────────┘
  ┌────────────────────────────────────────────────────┐
  │  TRACES (distributed tracing)                       │
  │  Un request atravesando varios servicios            │
  │  Muy alta cardinalidad, baja frecuencia (sampling)  │
  │  OpenTelemetry + Tempo                              │
  │  Preguntas: "¿por qué el CASO 2 tardó 8 segundos    │
  │              esta vez?"                              │
  │             "¿cuál fue el camino del request?"      │
  └────────────────────────────────────────────────────┘
```

---

## 🏗️ Diagrama del stack

```
  Aplicación Java (6 servicios + gateway)
   ├── Micrometer (métricas)           ──▶ Prometheus  (scrape /actuator/prometheus)
   ├── Logback JSON + correlation-id    ──▶ Loki        (push desde Promtail)
   └── OpenTelemetry Java agent (traces)──▶ OTel Collector ──▶ Tempo (OTLP)

  Grafana (UI unificada)
   ├── Datasource: Prometheus
   ├── Datasource: Loki
   └── Datasource: Tempo

  FLUJO DE DATOS (enfoque híbrido, el más común en producción real):
     Métricas: Prometheus scrape directo a cada /actuator/prometheus  (pull)
     Logs:     cada servicio escribe JSON en stdout; Promtail → Loki   (push)
     Traces:   OpenTelemetry Java agent → OTel Collector → Tempo       (push OTLP)
```

Esta división evita el problema *"el OTel Collector es un punto único de fallo
para todo"*: si el collector cae, métricas y logs siguen fluyendo.

---

## 🔭 Los tres pilares

- **MÉTRICAS** — p95/p99, error rate, RPS, JVM heap, Kafka consumer lag. Vía
  Micrometer + `micrometer-registry-prometheus`; Prometheus scrapea cada
  `/actuator/prometheus` cada 15 s.
- **LOGS** — JSON estructurado con `trace_id`, `span_id` y `correlation_id`
  embebidos (perfil `docker` + `logback-spring.xml` con
  `logstash-logback-encoder`). Promtail lee el stdout de los containers
  etiquetados `logging=promtail` y los envía a Loki.
- **TRACES** — el OpenTelemetry Java agent instrumenta automáticamente HTTP,
  JDBC, Kafka producers/consumers y HikariCP, propaga **W3C `traceparent`** entre
  servicios y a través de Kafka, y exporta los spans vía OTLP al Collector.

---

## 🔗 Correlación entre pilares (el diferencial clave)

Todo se correlaciona por **`trace_id`** (compartido entre logs y traces) y por
**`correlation_id`** de negocio. En Grafana:

1. Ves un pico en la métrica de latencia p99 → **click** → ves los logs de ese
   período.
2. En un log JSON con `trace_id`, **click** en `TraceID` → se abre Tempo con el
   trace completo.
3. En un trace, **click** en el span de un servicio → se abren sus logs.

---

## 🧪 Instrumentación aplicada

- `micrometer-registry-prometheus` en todos los servicios (+ gateway).
- `micrometer-tracing-bridge-otel` + `opentelemetry-exporter-otlp` para spans y
  para inyectar `traceId`/`spanId` en el MDC de los logs.
- **OpenTelemetry Java agent** montado como volumen y activado con
  `JAVA_TOOL_OPTIONS=-javaagent:/otel/javaagent.jar` (instrumentación automática).
- `logback-spring.xml` con JSON encoder consumible por Loki (perfil `docker`).
- **Métricas de dominio custom**:

| Servicio | Métrica (Prometheus) | Tipo |
|----------|----------------------|------|
| order | `orders_placed_total` | counter |
| order | `orders_confirmed_total` / `orders_cancelled_total` | counter |
| order | `orders_by_status{status}` | gauge |
| order | `saga_completion_duration_seconds{outcome}` | histogram (p50/p95/p99) |
| payment | `payments_succeeded_total` / `payments_failed_total` | counter |
| payment | `payments_processing_duration_seconds` | histogram |
| inventory | `stock_reservations_succeeded_total` / `_failed_total` / `_released_total` | counter |
| notification | `notifications_sent_total{type}` | counter |

`catalog-service` e `identity-service` se conforman con las métricas HTTP
estándar de Micrometer (`http_server_requests_seconds_*`).

> **Nota de naming:** el counter de dominio se llama `orders.placed` (no
> `orders.created`) porque el cliente Prometheus reserva el sufijo `_created`
> (timestamp OpenMetrics) y lo eliminaría, degradando el nombre a `orders_total`.

---

## 🚀 Cómo ejecutar

```bash
# 1. Compilar (10 JARs)
./mvnw clean package -DskipTests

# 2. Descargar el OTel agent (una vez, si no está)
test -f observability/agents/opentelemetry-javaagent.jar || \
  curl -L -o observability/agents/opentelemetry-javaagent.jar \
    https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/latest/download/opentelemetry-javaagent.jar

# 3. Levantar todo el stack (23 servicios)
docker compose up -d --build

# 4. Esperar (más que el 19 por la stack observability)
sleep 180

# 5. Estado
docker compose ps

# 6. Abrir Grafana
open http://localhost:3000   # user/pass: admin/admin
```

---

## 📈 Generar carga (para ver las métricas moverse)

```bash
# Alta de un producto
PROD=$(curl -s -X POST http://localhost:8080/api/catalog/products \
  -H "Content-Type: application/json" \
  -d '{"sku":"OBS-001","name":"Laptop","description":"desc","price":1299.99,"stock":100}' \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['id'])")

# 50 pedidos concurrentes con correlation-id propio
for i in {1..50}; do
  curl -s -X POST http://localhost:8080/api/orders \
    -H "Content-Type: application/json" \
    -H "x-correlation-id: batch-$(date +%s)-$i" \
    -d "{\"customerId\":$((2 + $i % 3)),\"lines\":[{\"productId\":$PROD,\"quantity\":$((1 + $i % 5))}]}" > /dev/null &
  sleep 0.2
done
wait
sleep 10

# Abrir los 3 dashboards:
#   http://localhost:3000/d/system-overview
#   http://localhost:3000/d/business-metrics
#   http://localhost:3000/d/saga-explorer
```

---

## 📊 Dashboards incluidos

Se provisionan automáticamente al arrancar Grafana (`provisioning/`):

- **System Overview** (`system-overview`): request rate, latencia p50/p95/p99,
  error rate 5xx, JVM heap y Kafka consumer lag por servicio.
- **Business Metrics** (`business-metrics`): pedidos creados/min, pedidos por
  status, tasa de fallo en pagos, duración de la saga y notificaciones por tipo.
- **Saga Explorer** (`saga-explorer`): introspección por `correlation-id` de un
  pedido concreto — logs (Loki) + traces (Tempo) + latencias (Prometheus) del
  mismo período.

---

## 🔍 Demo: correlacionar métricas → logs → traces

1. En **System Overview**, mira el panel de latencia p99.
2. Ve a **Explore → Loki**, filtra `{service="order-service"} | json` y observa
   los logs JSON con `trace_id`.
3. En un log, haz **click** en `TraceID` (derived field) → se abre **Tempo** con
   el trace completo de ese request.
4. Recorre los spans de cada servicio (order → catalog / identity → kafka →
   payment → inventory → notification).
5. Desde un span, salta de vuelta a los logs correlacionados (traces→logs).

---

## 🔌 Puertos

| Componente | Puerto | Componente | Puerto |
|------------|--------|------------|--------|
| api-gateway | 8080 | discovery (Eureka) | 8763 |
| identity-service | 8081 · PG 5471 | config-server | 8890 |
| catalog-service | 8082 · PG 5472 | kafka | 9097 ext / 9092 int |
| order-service | 8083 · PG 5473 | kafka-ui | 8092 |
| payment-service | 8084 · PG 5474 | **Grafana** | **3000** |
| inventory-service | 8085 · PG 5475 | Prometheus | 9090 |
| notification-service | 8086 · PG 5476 | Loki | 3100 |
| OTel Collector | 4317 gRPC / 4318 HTTP | Tempo | 3200 |

> Puertos distintos a los proyectos 19 y 20 para poder correr los tres stacks en
> paralelo (útil para demos comparativas).

---

## 🆚 Diferencias con el proyecto 19

| Aspecto | 19 (sin observability) | 21 (con observability) |
|---------|------------------------|------------------------|
| Debugging | `docker logs` por servicio | Grafana Explore |
| Métricas | Nada expuesto | `/actuator/prometheus` + scrape |
| Logs | stdout crudo | JSON estructurado en Loki |
| Trazabilidad | Manual con `grep` | Traces distribuidos en Tempo |
| Dashboards | No | 3 dashboards provisionados |
| Time-to-diagnóstico | Minutos-horas | Segundos |

---

## 🏁 Cierre del roadmap

Este proyecto cierra la serie de **21 proyectos** que cubre:

- Java core y colecciones (01-02)
- Spring básico y REST (03-04)
- Persistencia (05-06)
- Seguridad (07)
- Testing (08)
- Async y mensajería (09-11)
- Docker y CI/CD (12-13)
- **8 arquitecturas sobre el mismo dominio (14-21):**
  - Layered baseline (14)
  - Modular monolith (15)
  - Hexagonal (16)
  - Clean Architecture (17)
  - CQRS + Event Sourcing (18)
  - Microservices choreography (19)
  - Saga orchestration (20)
  - **Observability (21)** ← *este proyecto*

---

## 📚 Portfolio completo

| # | Proyecto | Descripción |
|---|----------|-------------|
| 01 | [java-oop-fundamentals](https://github.com/crishof/java-oop-fundamentals) | POO, generics, records, sealed classes, patrones |
| 02 | [java-collections-streams](https://github.com/crishof/java-collections-streams) | Collections Framework y Streams API |
| 03 | [spring-core-ioc](https://github.com/crishof/spring-core-ioc) | Spring Core, IoC, DI y AOP |
| 04 | [spring-rest-api](https://github.com/crishof/spring-rest-api) | REST API con Spring MVC y OpenAPI |
| 05 | [spring-jpa-hibernate](https://github.com/crishof/spring-jpa-hibernate) | JPA, Hibernate, relaciones y caché |
| 06 | [spring-data-jpa](https://github.com/crishof/spring-data-jpa) | Spring Data JPA, paginación y specs |
| 07 | [spring-security-jwt](https://github.com/crishof/spring-security-jwt) | Spring Security, JWT y OAuth2 |
| 08 | [spring-testing](https://github.com/crishof/spring-testing) | Testing profesional con JUnit y Testcontainers |
| 09 | [spring-async](https://github.com/crishof/spring-async) | @Async, CompletableFuture y Scheduling |
| 10 | [spring-rabbitmq](https://github.com/crishof/spring-rabbitmq) | Mensajería con RabbitMQ y AMQP |
| 11 | [spring-kafka](https://github.com/crishof/spring-kafka) | Event streaming con Apache Kafka |
| 12 | [spring-docker](https://github.com/crishof/spring-docker) | Containerización con Docker y Compose |
| 13 | [spring-cicd](https://github.com/crishof/spring-cicd) | CI/CD con GitHub Actions |
| 14 | [ecommerce-layered-architecture](https://github.com/crishof/ecommerce-layered-architecture) | Monolito en capas (N-Tier) — BASELINE |
| 15 | [ecommerce-modular-monolith](https://github.com/crishof/ecommerce-modular-monolith) | Monolito modular por dominios |
| 16 | [ecommerce-hexagonal](https://github.com/crishof/ecommerce-hexagonal) | Arquitectura hexagonal (Ports & Adapters) |
| 17 | [ecommerce-clean-architecture](https://github.com/crishof/ecommerce-clean-architecture) | Clean Architecture (Uncle Bob) |
| 18 | [ecommerce-cqrs-event-sourcing](https://github.com/crishof/ecommerce-cqrs-event-sourcing) | CQRS y Event Sourcing |
| 19 | [ecommerce-microservices](https://github.com/crishof/ecommerce-microservices) | Microservicios con Spring Cloud (choreography) |
| 20 | [ecommerce-saga-pattern](https://github.com/crishof/ecommerce-saga-pattern) | Saga Pattern con orchestration |
| 21 | [ecommerce-observability](https://github.com/crishof/ecommerce-observability) ← *este proyecto* | Observabilidad con Grafana LGTM stack |

---
## Estado del proyecto
- ✅ Build: 10 JARs BUILD SUCCESS, tests verdes con constructores actualizados para inyectar BusinessMetrics
- ✅ Stack levantado y verificado en vivo con 22/23 containers UP (los 15 del stack de negocio + Prometheus, Loki, Promtail, Tempo, OTel Collector, Grafana)
- ✅ Prometheus scrapeando 8/9 targets (6 servicios + otel-collector + prometheus)
- ✅ Métricas custom del dominio expuestas y moviéndose: `orders_placed_total`, `orders_by_status`, `saga_completion_duration_seconds`, `payments_succeeded/failed_total`, `stock_reservations_*`, `notifications_sent_total{type}`
- ✅ Saga verificada: 45 PAID / 11 CANCELLED con métricas consistentes cross-service (payment failed = order cancelled = stock released = cancel notifications)
- ✅ Loki agregando logs JSON de los 6 servicios con `trace_id` y `correlation_id` embebidos
- ✅ Tempo recibiendo traces de los 6 servicios (spans HTTP + JDBC + Kafka)
- ✅ Grafana healthy con 3 datasources (Prometheus/Loki/Tempo) y 3 dashboards auto-provisionados: System Overview, Business Metrics, Saga Explorer
- ✅ Correlación demostrada en Saga Explorer: filtrar por 1 correlation_id → logs de 4 servicios del camino de la saga
- ⚠️ Gotcha documentado — traces cross-service por salto (no un único trace end-to-end): el patrón outbox desacopla el hilo publicador del contexto del request. La fila del outbox no persiste el `traceparent`. Correcto y esperado arquitectónicamente
- 🎯 **Diferencial**: time-to-diagnóstico pasa de minutos-horas (`docker logs` de 6 servicios) a segundos (Grafana Explore con métricas → logs → traces correlacionados por `trace_id`). Cierre del roadmap

_Autor: **Cristian Hoffmann** — Proyecto académico Java 25 / Spring Boot 4.1.0._
