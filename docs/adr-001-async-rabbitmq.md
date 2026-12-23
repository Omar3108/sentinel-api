# ADR-001: Desacoplamiento Asíncrono del Escaneo Web con RabbitMQ y Dead Letter Queue (DLQ)

- **Estado:** Aceptado
- **Fecha:** 2026-12-21
- **Contexto:** SentinelAPI (Spring Boot 3 / Java 21)

---

## 1. Contexto y Problema

SentinelAPI monitorea cambios en páginas web externas tanto de forma periódica (`@Scheduled`) como bajo demanda (`POST /api/v1/sources/{id}/scan`). Realizar la descarga HTTP, el parseo HTML (Jsoup), el almacenamiento de snapshots en S3/MinIO y la inferencia con IA de manera **síncrona** dentro del hilo HTTP presenta varios riesgos críticos:

1. **Latencia impredecible y agotamiento de hilos:** Sitios externos lentos o caídos bloquearían hilos del servidor web, degradando endpoints rápidos como `GET /api/v1/alerts/digest`.
2. **Picos de carga (*thundering herd*):** Cuando el planificador dispara decenas o cientos de revisiones simultáneas, el proceso sufriría picos de memoria y CPU.
3. **Falta de aislamiento ante fallos:** Un error transitorio de red o un *timeout* perdería el trabajo de escaneo sin trazabilidad ni mecanismo controlado de cuarentena para mensajes venenosos (*poison messages*).

## 2. Decisión

Adoptar una arquitectura **orientada a eventos asíncronos** usando **RabbitMQ** (Spring AMQP):

1. **Productores livianos (`202 Accepted`):** Tanto el endpoint manual `POST /api/v1/sources/{id}/scan` como el `ScheduledScanProducer` publican únicamente un evento liviano `ScanJobMessage(jobId, sourceId, url, cssSelector, triggeredAt)` en el exchange `sentinel.scan.exchange` y responden inmediatamente `202 Accepted`.
2. **Cola principal + Dead Letter Queue (DLQ):**
   - Cola principal: `scan_jobs` (durable), configurada con `x-dead-letter-exchange: sentinel.scan.dlx` y `x-dead-letter-routing-key: scan.dlq`.
   - Cola de mensajes fallidos: `scan_jobs_dlq` (durable), vinculada a `sentinel.scan.dlx`.
3. **Worker idempotente y resiliente:**
   - El consumidor `@RabbitListener(queues = "scan_jobs")` descarga el HTML protegido por **Resilience4j** (`@TimeLimiter` 5s, `@Retry` con *Exponential Backoff* y `@CircuitBreaker`).
   - Extrae el texto limpio con **Jsoup**, calcula su hash **SHA-256** y lo compara con `sources.last_hash`.
   - Si el hash es idéntico, finaliza de forma **idempotente** sin escribir en MinIO ni invocar al LLM (ahorro de almacenamiento y tokens).
   - Si el fallo persiste tras agotar los reintentos o abrirse el *Circuit Breaker*, el listener lanza `AmqpRejectAndDontRequeueException`, enviando el mensaje automáticamente a `scan_jobs_dlq` sin entrar en bucles infinitos.

## 3. Alternativas Consideradas

| Alternativa | Ventajas | Desventajas / Motivo de descarte |
|---|---|---|
| **Ejecución síncrona en el request HTTP** | Más simple de implementar inicialmente | Alta latencia, timeouts en cliente, nula tolerancia a picos y sin DLQ |
| **`@Async` en memoria (`ThreadPoolTaskExecutor`)** | Sin infraestructura adicional | Si el contenedor se reinicia se pierden los jobs en cola; no escala horizontalmente entre réplicas |
| **Apache Kafka** | Alto throughput y retención de log | Sobredimensionado y costoso en memoria/operación para colas de trabajo (*work queues*); RabbitMQ ofrece routing + DLQ nativos y tier gratuito en CloudAMQP |

## 4. Consecuencias

- **Positivas:**
  - Respuestas de API en `< 15 ms` (`202 Accepted`).
  - Control de concurrencia (*backpressure*) desde el `SimpleRabbitListenerContainerFactory`.
  - Aislamiento total de fallos externos mediante Resilience4j + `scan_jobs_dlq`, auditable desde el panel de RabbitMQ (`http://localhost:15672`).
  - Propagación transparente de `traceId` (Micrometer Observation / OpenTelemetry) desde el request HTTP hasta el Worker.
- **Negativas / Trade-offs:**
  - Consistencia eventual: el resultado del escaneo no se devuelve en la respuesta del `POST /scan`, sino que actualiza el estado de la fuente y genera alertas de forma asíncrona.
  - Requiere operar un broker AMQP (mitigado con Docker local y CloudAMQP Free Tier en producción).
