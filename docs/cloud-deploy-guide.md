# Guía de Despliegue Gratis (Fase 3.5) y Práctica LocalStack (Fase 3.1)

## 1. Práctica AWS con Terraform + LocalStack ($0 USD)

Levanta el emulador local de AWS (S3, SQS, IAM, STS) incluido en el perfil `localstack` de `docker-compose.yml`:

```powershell
docker compose --profile localstack up -d localstack
```

Si tienes `terraform` instalado en tu máquina:

```powershell
cd infra
terraform init
terraform plan
terraform apply -auto-approve
```

*(Si no deseas instalar Terraform en Windows, puedes ejecutarlo directamente desde su contenedor oficial conectado a la red de Docker):*

```powershell
docker run --rm --network host -v "${PWD}/infra:/infra" -w /infra hashicorp/terraform:1.9 init
docker run --rm --network host -v "${PWD}/infra:/infra" -w /infra hashicorp/terraform:1.9 apply -auto-approve
```

---

## 2. Despliegue 100% Gratis en Internet (Render / Koyeb + Neon + Upstash + CloudAMQP)

### Paso A: PostgreSQL + `pgvector` en Neon.tech
1. Crea un proyecto gratuito en [Neon.tech](https://neon.tech/).
2. Copia el connection string y conviértelo a formato JDBC:
   `DATABASE_URL=jdbc:postgresql://<host>/<dbname>?sslmode=require`
   `POSTGRES_USER=<usuario>`
   `POSTGRES_PASSWORD=<password>`
   *(Flyway activará automáticamente `CREATE EXTENSION IF NOT EXISTS vector;` y creará todas las tablas e índices al arrancar).*

### Paso B: Redis en Upstash
1. Crea una base Redis gratuita (TLS activado) en [Upstash](https://upstash.com/).
2. Configura en variables de entorno:
   `SPRING_DATA_REDIS_URL=rediss://default:<password>@<endpoint>:6379`

### Paso C: RabbitMQ en CloudAMQP
1. Crea una instancia gratuita (*Little Lemur*) en [CloudAMQP](https://www.cloudamqp.com/).
2. Copia la URL AMQPS y configúrala como:
   `SPRING_RABBITMQ_ADDRESSES=amqps://<user>:<password>@<host>/<vhost>`

### Paso D: Almacenamiento S3 Compatible Gratis (Cloudflare R2 Free Tier - 10 GB/mes)
1. Crea un bucket en Cloudflare R2 (`sentinel-snapshots`) y genera llaves S3 API:
   `MINIO_ENDPOINT=https://<account_id>.r2.cloudflarestorage.com`
   `MINIO_ROOT_USER=<access_key_id>`
   `MINIO_ROOT_PASSWORD=<secret_access_key>`
   `MINIO_BUCKET=sentinel-snapshots`

### Paso E: Observabilidad en Grafana Cloud Free (Opcional)
1. En Grafana Cloud → **OpenTelemetry (OTLP)** genera credenciales:
   `OTEL_EXPORT_ENABLED=true`
   `OTEL_EXPORTER_OTLP_ENDPOINT=https://otlp-gateway-<region>.grafana.net/otlp/v1/traces`

### Paso F: Hosting del Contenedor en Render.com o Koyeb
1. Conecta tu repositorio GitHub `sentinel-api`.
2. Selecciona **Docker** (usa automáticamente el `Dockerfile` multi-etapa con Java 21 Alpine y usuario `sentinel` no-root).
3. Añade las variables anteriores junto con `GEMINI_API_KEY`, `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID` y `SERVER_PORT=8081`.
4. Verifica salud en `https://<tu-app>.onrender.com/actuator/health`.
