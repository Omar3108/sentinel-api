# SentinelAPI — Plataforma Inteligente de Monitoreo Web con Resiliencia e IA Verificable

Plataforma backend construida con **Java 21** y **Spring Boot 3.4** que detecta cambios relevantes en páginas web de forma asíncrona, almacena evidencia cruda en **S3 / MinIO**, filtra ruido y alucinaciones con **Spring AI + Guardrails deterministas**, notifica en tiempo real a **Telegram** y expone búsqueda histórica híbrida (**RAG con `pgvector` + Full-Text Search**).

---

## Arquitectura del Sistema

```mermaid
flowchart LR
    Client["Cliente / Cron"] -->|"HTTP REST"| Filter["Bucket4j Rate Limiter<br/>(Redis)"]
    Filter --> API["Spring Boot 3 API"]
    API -->|"Cache-Aside"| Redis[("Redis 7")]
    API -->|"202 Accepted + traceId"| Exchange["RabbitMQ<br/>scan_jobs"]
    Exchange -->|"Fallo tras Retries / CB"| DLQ["Dead Letter Queue<br/>scan_jobs_dlq"]
    Exchange --> Worker["ScanJobWorker<br/>(Idempotente SHA-256)"]
    Worker -->|"Resilience4j<br/>TimeLimiter + Retry + CB"| Web["Páginas Externas<br/>(RestClient + Jsoup)"]
    Worker -->|"HTML Crudo"| MinIO[("MinIO / AWS S3")]
    Worker -->|"Structured Outputs<br/>+ Guardrails"| AI["Spring AI<br/>(Gemini / Groq)"]
    AI -->|"Cita Verificada"| PG[("PostgreSQL 16<br/>+ pgvector HNSW")]
    AI -->|"Alerta Confirmada"| TG["Telegram Bot"]
    API -->|"POST /api/v1/ask<br/>Búsqueda Híbrida"| PG
```

---

## Stack y Decisiones de Ingeniería (ADRs)

- **Persistencia e Índices Auditados:** PostgreSQL 16 + `pgvector` gestionado con **Flyway** ([V1__init.sql](src/main/resources/db/migration/V1__init.sql)) y auditado con `EXPLAIN ANALYZE` sobre 5,000 filas confirmando *Index Scan* `< 0.05 ms` ([docs/sql-audit.sql](docs/sql-audit.sql)).
- **Caché y Protección contra Abuso:** Patrón *Cache-Aside* en Redis (`@Cacheable` / `@CacheEvict`) para `/api/v1/alerts/digest` y Rate Limiting distribuido con **Bucket4j + Lettuce** (`429 Too Many Requests` + `Retry-After`).
- **Asincronía, Idempotencia y Resiliencia:** Desacoplamiento mediante **RabbitMQ** (`scan_jobs` + `scan_jobs_dlq`), deduplicación por hash **SHA-256**, snapshots en **MinIO** (AWS SDK v2) y protección con **Resilience4j** (`@TimeLimiter` 5s, `@Retry` *Exponential Backoff*, `@CircuitBreaker`). Ver [ADR-001](docs/adr-001-async-rabbitmq.md).
- **Observabilidad End-to-End:** Logs estructurados JSON (`logstash-logback-encoder`), métricas Prometheus (`/actuator/prometheus`) y trazabilidad **OpenTelemetry** propagando el mismo `traceId` desde la petición HTTP a través de RabbitMQ hasta el Worker.
- **IA sin Alucinaciones + RAG Híbrido + Evals:** *Structured Outputs* (`record ChangeAnalysis`), delimitadores XML anti-*Prompt Injection*, verificación literal en Java de `evidenceQuote` antes de notificar a Telegram, RAG híbrido (`pgvector` HNSW + FTS GIN) y suite JUnit de **20 Evals** ([evals-dataset.json](src/test/resources/evals-dataset.json)) con meta de **Precisión y Recall > 90%**. Ver [ADR-002](docs/adr-002-ai-guardrails-rag.md).
- **Infraestructura como Código & CI/CD:** Módulos **Terraform** compatibles con **LocalStack** ([infra/main.tf](infra/main.tf)), [Dockerfile](Dockerfile) multi-etapa (Java 21 Alpine + usuario `sentinel` no-root) y pipeline en GitHub Actions ([.github/workflows/ci.yml](.github/workflows/ci.yml)).

---

## Inicio Rápido Local ($0 USD)

### 1. Configurar credenciales locales
Copia `.env.example` a `.env` y agrega tu `GEMINI_API_KEY` (Google AI Studio Free Tier) y credenciales de tu Bot de Telegram (`TELEGRAM_BOT_TOKEN` y `TELEGRAM_CHAT_ID`):

```powershell
Copy-Item .env.example .env
```

### 2. Levantar infraestructura (PostgreSQL `pgvector`, Redis, RabbitMQ y MinIO)
```powershell
docker compose up -d
docker ps
```
- **RabbitMQ Management UI:** `http://localhost:15672` (`sentinel` / `sentinel_dev_pass`)
- **MinIO Console:** `http://localhost:9001` (`sentinel_minio` / `sentinel_minio_pass`)

### 3. Ejecutar la aplicación
```powershell
mvn spring-boot:run
```
La API arranca en `http://localhost:8081` (configurable vía `SERVER_PORT`).

---

## Endpoints Principales

### Registrar una fuente a monitorear (Modo general o Cazador de Vacantes <= 7 días)
```bash
# Modo Cazador de Vacantes (RSS/Atom o HTML, filtra ofertas <= 7 días y envía enlace directo a Telegram)
curl -X POST http://localhost:8081/api/v1/sources \
  -H "Content-Type: application/json" \
  -d '{
    "name": "We Work Remotely - Backend",
    "url": "https://weworkremotely.com/categories/remote-back-end-programming-jobs.rss",
    "checkIntervalMinutes": 60,
    "filterCriteria": "Desarrollador Backend Java / Spring Boot, remoto en LATAM, Junior o Mid",
    "maxAgeDays": 7
  }'
```

### Disparar un escaneo asíncrono (`202 Accepted`, protegido con Bucket4j)
```bash
curl -i -X POST http://localhost:8081/api/v1/sources/<SOURCE_ID>/scan
```

### Consultar el digest de alertas recientes (cacheado en Redis)
```bash
curl http://localhost:8081/api/v1/alerts/digest?hours=24&limit=20
```

### Consultar memoria histórica con RAG híbrido (`pgvector` + FTS)
```bash
curl -X POST http://localhost:8081/api/v1/ask \
  -H "Content-Type: application/json" \
  -d '{
    "question": "¿Qué cambios de precios o vulnerabilidades críticas se detectaron?",
    "topK": 5
  }'
```

---

## Suite de Pruebas y Evals de IA

Ejecutar toda la suite de integración + Evals (Precisión y Recall > 90%):

```powershell
mvn test
```

Ejecutar únicamente la suite de evaluación de IA sobre los 20 escenarios reales/ruido/prompt-injection:

```powershell
mvn test -Dtest=AiEvalSuiteTest
```

---

## Pruebas de Carga y Benchmarks (`k6`)

El directorio [load-tests/](load-tests/README.md) incluye dos scripts reproducibles con **Grafana k6** (ejecutables vía Docker sin instalar `k6`):

- **[digest-cache-benchmark.js](load-tests/digest-cache-benchmark.js):** compara latencia P50/P95/P99 de `GET /api/v1/alerts/digest` en **Cache Miss (PostgreSQL)** vs. **Cache Hit (Redis Cache-Aside)** bajo concurrencia.
- **[rate-limit-burst.js](load-tests/rate-limit-burst.js):** lanza una ráfaga concurrente de 15 peticiones a `POST /api/v1/sources/{id}/scan` validando que **Bucket4j + Redis** permita exactamente `5` (`202 Accepted`) y rechace `10` (`429 Too Many Requests` + `Retry-After` + `ProblemDetail`).

```powershell
Get-Content load-tests\digest-cache-benchmark.js -Raw | docker run --rm -i `
  --add-host=host.docker.internal:host-gateway `
  -e BASE_URL=http://host.docker.internal:8081 `
  grafana/k6 run -
```

### Resultados medidos en local (Docker Compose + `grafana/k6`)

| Escenario | Carga | Throughput / Resultado | Latencia (avg / P95) | Checks |
| --- | --- | --- | --- | --- |
| `GET /api/v1/alerts/digest` (Cache-Aside Redis + PostgreSQL) | 15–25 VUs · 30s | **145,184 reqs (~4,509 req/s)** · `0.00%` errores | **4.02 ms / 6.88 ms** (cache hit) · **3.96 ms / 7.85 ms** (cache miss) | `100.00%` |
| `POST /api/v1/sources/{id}/scan` (Bucket4j + Redis Rate Limit) | 5 VUs · ráfaga 15 reqs | **5** `202 Accepted` · **10** `429 Too Many Requests` (`Retry-After` + `ProblemDetail`) | **28.88 ms / 74.73 ms** | `100.00%` |

---

## Práctica Cloud con Terraform + LocalStack y Despliegue Gratis

Consulta la guía detallada paso a paso en [docs/cloud-deploy-guide.md](docs/cloud-deploy-guide.md) para:
1. Ejecutar `terraform apply` contra **LocalStack** local ($0 USD).
2. Desplegar el contenedor en **Render.com / Koyeb** conectado a **Neon.tech** (`pgvector`), **Upstash** (Redis), **CloudAMQP** (RabbitMQ), **Cloudflare R2** y **Grafana Cloud**.
