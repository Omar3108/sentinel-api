# Load & Resilience Benchmarks (`k6`)

Pruebas reproducibles de rendimiento y protección contra abuso sobre `SentinelAPI` usando [Grafana k6](https://k6.io/) (vía Docker, sin necesidad de instalar `k6` localmente).

## Escenarios incluidos

| Script | Qué valida | Criterio de éxito |
| --- | --- | --- |
| [`digest-cache-benchmark.js`](digest-cache-benchmark.js) | `GET /api/v1/alerts/digest` comparando **Cache Miss (PostgreSQL)** vs. **Cache Hit (Redis Cache-Aside)** bajo 15–25 VUs concurrentes | `http_req_failed < 1%`, `p(95) < 50ms` en cache hit |
| [`rate-limit-burst.js`](rate-limit-burst.js) | Ráfaga concurrente de 15 peticiones a `POST /api/v1/sources/{id}/scan` validando **Bucket4j + Redis** (capacidad por defecto: 5 req / 60s) | Exactamente `5` respuestas `202 Accepted` y `10` respuestas `429 Too Many Requests` con `Retry-After` y `ProblemDetail` |

## Cómo ejecutar (con Docker)

1. Levanta la infraestructura y la API en local:

   ```powershell
   docker compose up -d
   mvn spring-boot:run
   ```

2. Ejecuta el benchmark de caché Redis vs. PostgreSQL:

   ```powershell
   Get-Content load-tests\digest-cache-benchmark.js -Raw | docker run --rm -i `
     --add-host=host.docker.internal:host-gateway `
     -e BASE_URL=http://host.docker.internal:8081 `
     grafana/k6 run -
   ```

3. Ejecuta la prueba de ráfaga del Rate Limiter (Bucket4j):

   ```powershell
   Get-Content load-tests\rate-limit-burst.js -Raw | docker run --rm -i `
     --add-host=host.docker.internal:host-gateway `
     -e BASE_URL=http://host.docker.internal:8081 `
     grafana/k6 run -
   ```

*(Si tienes `k6` instalado localmente, también puedes ejecutar `k6 run load-tests/digest-cache-benchmark.js` y `k6 run load-tests/rate-limit-burst.js` directamente.)*
