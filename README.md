# FluxGateShield — Multi-tenant API Gateway

A production-style **multi-tenant API gateway platform** built with Spring Boot 4, Kafka, Redis, MySQL and MongoDB.
Companies (tenants) register their backend APIs as **routes**. The gateway authenticates the caller, enforces
per-route and per-consumer policies, forwards the request, and streams every request into an analytics pipeline.

**Release V1** · Java 21 · Spring Boot 4.1.2 · 3 microservices · 254 automated unit tests · security-hardened and independently audited.

```
                         ┌──────────────────────────┐
   Platform / Tenant ───►│  API Management Service  │  :8081   MySQL (routes, orgs, users, consumers, audit)
   admin (browser)       │  control plane + console │
                         └────────────┬─────────────┘
                                      │ Kafka: gateway-configuration-events (published after DB commit)
                                      ▼
   API client  ─────────►┌──────────────────────────┐ ───────► Tenant backend(s)
   (app, curl)           │   Smart Gateway Service  │  :8080   (SSRF-guarded)
        via NGINX / Caddy│  data plane (2+ nodes)   │◄──────── Redis (rate limits, quotas,
                         └────────────┬─────────────┘           idempotency, cache)
                                      │ Kafka: gateway-traffic-events (1 event per request)
                                      ▼
                         ┌──────────────────────────┐
   Admin (browser) ─────►│    Analytics Service     │  :8082   MongoDB (request logs, per-minute metrics)
   dashboard + JWT       └──────────────────────────┘

   Observability: Prometheus :9090 · Grafana :3000 · Alertmanager :9093
```

## Highlights

- **Control plane / data plane split.** Management stores configuration in MySQL; gateways keep an in-memory copy, never query MySQL per request, and keep the last good configuration if Management or Kafka is down.
- **Near-instant config propagation.** Route changes are published to Kafka *after commit*; every gateway instance (own consumer group) reloads in ~170 ms, with a 60 s scheduled refresh as backup.
- **Consumer authentication.** API keys (hashed) and JWT (JWKS), per route: `NONE`, `API_KEY`, `JWT`, `API_KEY_OR_JWT`.
- **Resilience.** Per-instance circuit breaker, bulkhead, retry, upstream health checks and load balancing, canary / blue-green, response cache, idempotency keys.
- **Fail-closed rate limiting.** Atomic Redis Lua fixed-window limiter shared by all gateway nodes; if Redis is unavailable the gateway answers `503 POLICY_UNAVAILABLE` instead of letting traffic through.
- **Multi-tenant isolation.** A tenant admin sees and changes only its own organization, routes and analytics.
- **Reliable analytics.** Event id = Mongo `_id` (redeliveries ignored), retry then dead-letter topics, per-minute pre-aggregated metrics.
- **Production deployment included.** Single-host Docker Compose stack behind Caddy (automatic HTTPS), least-privilege database users, backup script. See [DEPLOYMENT.md](DEPLOYMENT.md).

## Services

| Service | Port | Responsibility | Storage |
|---|---|---|---|
| **API-Management-Service** | 8081 | Organizations, tenant admins, routes + versions, consumers / plans / API keys, audit log, JWT login, admin console. | MySQL (Flyway) |
| **Smart-gateway-Service** | 8080 | Receives all client traffic, applies the route policies, forwards to the tenant backend, publishes a traffic event per request. | Redis |
| **Analytics-Service** | 8082 | Consumes traffic events, stores logs and per-minute metrics, serves the analytics API and dashboard. | MongoDB |

## What happens to one request

`GatewayService.handle()` runs these steps; any step can stop the request with a structured error.

| # | Step | Typical result |
|---|---|---|
| 1 | Match the most specific active route | 404 `ROUTE_NOT_FOUND` |
| 2 | IP allow/deny filter, CORS preflight | 403 / preflight answer |
| 3 | HTTP method allowed? | 405 `METHOD_NOT_ALLOWED` |
| 4 | Consumer authentication (API key / JWT, per route) | 401 / 403 |
| 5 | Rate limit (Redis + Lua), then plan quota | 429 `RATE_LIMITED`, 503 `POLICY_UNAVAILABLE` |
| 6 | WAF rules | 403 |
| 7 | Response cache lookup | cached answer |
| 8 | Idempotency for POST (`Idempotency-Key`) | replay / 400 / 409 / 422 |
| 9 | Bulkhead, circuit breaker | 503 |
| 10 | SSRF guard on the resolved target address | 403 |
| 11 | Header rules / body transform, proxy to backend | 502 `TARGET_UNAVAILABLE`, 504 `TARGET_TIMEOUT` |
| ✓ | **Always:** publish a traffic event to Kafka (never blocks the request) | |

Every error has the same JSON shape:

```json
{ "status": 429, "error": "RATE_LIMITED", "message": "Rate limit exceeded, try again later",
  "correlationId": "5f0c…", "timestamp": "2026-11-26T10:15:30" }
```

## Security

- **Passwords and keys:** BCrypt everywhere; all secrets come from environment variables (`.env`, never committed). The platform refuses to start if the configured admin or gateway account is missing or still has a placeholder password.
- **SSRF defence in depth:** route targets are validated in Management (`TargetUrlPolicy`) and again at call time in the gateway (`TargetAddressGuard`). Private ranges are blocked unless explicitly allow-listed (`FLUXGATESHIELD_ALLOWED_PRIVATE_TARGETS`).
- **Tokens are live-checked:** a JWT is accepted only while its user still exists, is enabled and has the same role and organization (`ActiveUserJwtConverter`) — deleting a user takes effect immediately.
- **Strict request bodies:** unknown JSON fields are rejected with `400` instead of being silently ignored (10 request DTOs and 16 policy classes).
- **Login protection:** 5 attempts / 15 min per user + IP, 20 / min per IP.
- **Edge hardening (production):** Caddy replaces untrusted `X-Forwarded-For`, blocks `/actuator/*` and `/health/upstreams` from the internet, only ports 80/443 are public; MongoDB uses a least-privilege application user.
- **Supply chain:** dependency overrides (lz4-java, snappy-java) — Trivy reports 0 HIGH / CRITICAL findings on the application images.

Details: [docs/SECRET_ROTATION_CHECKLIST.md](docs/SECRET_ROTATION_CHECKLIST.md).

## Run it locally

**Requirements:** Java 21+, Maven (or the included `mvnw`), Docker Desktop, and local MySQL 8 + MongoDB (they are not part of the development compose file).

```bash
# 1. configuration: copy the template and fill in every value
cp .env.example .env

# 2. infrastructure: Redis + Kafka
docker compose up -d

# 3. the three services (IntelliJ "Run", or three terminals), in this order
cd API-Management-Service && ./mvnw spring-boot:run     # :8081
cd Smart-gateway-Service  && ./mvnw spring-boot:run     # :8080
cd Analytics-Service      && ./mvnw spring-boot:run     # :8082

# 4. a demo backend (echoes every request as JSON)
docker run -d -p 9000:80 kennethreitz/httpbin
```

Or run everything in Docker (builds the jars inside Docker). Profiles: `apps` (3 services), `ha` (second gateway + NGINX load balancer on :8000), `monitoring` (Prometheus, Grafana, Alertmanager):

```bash
docker compose --profile apps --profile ha --profile monitoring up -d --build
```

> Inside Docker the demo backend is not `localhost`; use `http://host.docker.internal:9000` as the target URL.
> `compose.yaml` and the HA compose files are for **local development only** (ports bound to `127.0.0.1`). For servers use `compose.prod.yaml`.

Admin console: **http://localhost:8081/console** (sign in as the platform admin, default username `Syed-Ayan`, password from `FLUXGATESHIELD_ADMIN_PASSWORD` in your `.env`).

## Try it with curl

```bash
# 1) platform admin login
PLATFORM=$(curl -s localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"Syed-Ayan","password":"'"$FLUXGATESHIELD_ADMIN_PASSWORD"'"}' | jq -r .token)

# 2) create an organization, activate it (assumes it got id 1)
curl -s localhost:8081/api/platform/organization -H "Authorization: Bearer $PLATFORM" \
  -H 'Content-Type: application/json' -d '{"name":"Acme Corp","slug":"acme"}'
curl -s -X PATCH localhost:8081/api/platform/organization/1/status -H "Authorization: Bearer $PLATFORM" \
  -H 'Content-Type: application/json' -d '{"status":"ACTIVE"}'

# 3) create its tenant admin and log in as tenant (use your own strong password)
curl -s localhost:8081/api/platform/organization/1/tenant-admin -H "Authorization: Bearer $PLATFORM" \
  -H 'Content-Type: application/json' -d '{"username":"acme-admin","password":"<strong-password>"}'
TENANT=$(curl -s localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"acme-admin","password":"<strong-password>"}' | jq -r .token)

# 4) register a route (authMode is required: NONE | API_KEY | JWT | API_KEY_OR_JWT)
curl -s localhost:8081/api/tenant/route -H "Authorization: Bearer $TENANT" -H 'Content-Type: application/json' -d '{
  "routeId":"orders-v1","name":"Orders API","pathPattern":"/acme/orders/**",
  "targetBasedUrl":"http://localhost:9000","targetPathPrefix":"/anything/orders",
  "authMode":"NONE","requestPerMinute":5,"responseTimeoutMs":3000,
  "idempotencyEnable":true,"active":true,"allowedMethods":["GET","POST"]}'

curl -s localhost:8080/health                       # routesLoaded should be >= 1

# 5) traffic through the gateway
curl -i localhost:8080/acme/orders/42               # 200 + X-RateLimit-* + X-Correlation-Id
for i in 1 2 3 4 5 6; do curl -s -o /dev/null -w '%{http_code}\n' localhost:8080/acme/orders/1; done   # ... 429
curl -i -X DELETE localhost:8080/acme/orders/1      # 405

# 6) idempotency: the second call returns the SAVED answer with "Idempotent-Replayed: true"
curl -i -X POST localhost:8080/acme/orders -H 'Idempotency-Key: pay-123' -d '{"amount":10}'
curl -i -X POST localhost:8080/acme/orders -H 'Idempotency-Key: pay-123' -d '{"amount":10}'
curl -i -X POST localhost:8080/acme/orders -H 'Idempotency-Key: pay-123' -d '{"amount":99}'   # 422

# 7) analytics
curl -s "localhost:8082/api/analytics/overview?range=1h" -H "Authorization: Bearer $TENANT"
```

## Admin console

One plain HTML/CSS/JS app served by Management (`static/console/`).

| Role | Pages |
|---|---|
| `PLATFORM_ADMIN` | Overview (all tenants, traffic, service health) · Organizations (create, edit, status, tenant admin, delete) · Analytics · System health · Settings |
| `TENANT_ADMIN` | Overview · Routes (create/edit, live URL preview, header rules, on/off switch, version history) · Route tester · Consumers / plans / API keys · Analytics · Audit log · Organization · System health · Settings |

## Analytics API

All endpoints need `Authorization: Bearer <JWT from Management>`. A tenant admin always sees only its own organization.

| Endpoint | Returns |
|---|---|
| `GET /api/analytics/overview?range=24h` | totals, error rate, avg / p95 / max latency, rate-limited count |
| `GET /api/analytics/timeseries?range=24h&routeId=orders-v1` | chart points (bucket size chosen automatically) |
| `GET /api/analytics/routes?range=7d` | per-route table sorted by traffic |
| `GET /api/analytics/logs?range=1h&outcome=RATE_LIMITED&limit=50` | raw request logs |

`range`: `15m`, `1h`, `6h`, `24h`, `7d`, `30d`.

## Data model

| Kafka topic | Flow | Notes |
|---|---|---|
| `gateway-configuration-events` (1 partition) | Management → every gateway (own consumer group = broadcast) | `auto.offset.reset=latest` |
| `gateway-traffic-events` (3 partitions) | Gateway → Analytics (shared group) | retry 5 × 3 s, then `.DLT` |

| Store | Content | Retention |
|---|---|---|
| Redis | rate-limit counters, quotas, idempotency records, response cache | TTL per key |
| MongoDB `request_logs` | one document per request | 30 days |
| MongoDB `route_metrics_minute` | org + route + minute counters (`$inc`) | 90 days |
| MySQL | organizations, users, routes + versions, consumers, plans, API keys, audit | Flyway-managed |

## Testing

```bash
./mvnw test                                        # unit tests, no Docker or database needed
FLUXGATESHIELD_INTEGRATION_TESTS=true ./mvnw test  # also full Spring context against real infrastructure (test environment only!)
```

- **254 unit tests, 0 failures** (Management 129, Gateway 95, Analytics 30).
- **End-to-end integration scenarios** (consumer auth, SSRF, idempotency, rate-limit fail-closed, Kafka retry / DLT, config propagation, security checks) were run against an isolated test environment. Evidence: [docs/INTEGRATION_TEST_EVIDENCE.md](docs/INTEGRATION_TEST_EVIDENCE.md).
- An independent read-only audit produced 15 findings; all were fixed and re-verified. Overview: [docs/RELEASE_V1_READINESS.md](docs/RELEASE_V1_READINESS.md).

## Deployment

`compose.prod.yaml` runs the complete stack on one host (MySQL, MongoDB, Redis, Kafka, the three services, two gateways behind NGINX, Caddy with automatic HTTPS, monitoring). Only ports 80 and 443 are public. Generate secrets with `scripts/generate-prod-env.sh`, back up with `scripts/backup-prod.sh`. Step by step: **[DEPLOYMENT.md](DEPLOYMENT.md)**.

## Known limitations (honest list)

- The production stack has not yet been run on a public server — see the roadmap.
- Kafka, Redis, MongoDB and MySQL **HA clusters exist as compose files but the applications are not yet wired to them**.
- No load / performance tests yet; JWT verification was tested against a self-made issuer only.
- Configuration is swapped as two separate atomic references (routes, then consumers); an atomic combined snapshot is planned.
- While Kafka is down, each request can pay up to ~1 s latency for the traffic-event publish.
- Login attempt limiter is in-memory (per instance).
- Re-creating a tenant admin with the same username in the same organization makes that user's old token valid again.

## Roadmap

Google Sign-In (OAuth2 / OIDC) · wire the apps to the HA clusters · Alertmanager notifications · atomic configuration snapshot · actuator on a separate management port · load tests · distributed tracing.

## Design decisions

- **Why a custom gateway instead of Spring Cloud Gateway?** To own the whole pipeline (multi-tenant routing, per-route policies from a control plane) and understand every step.
- **Fail closed vs. fail open:** rate limiting and SSRF checks fail closed; analytics fails open (it must never slow down or break traffic).
- **Idempotency:** a request hash protects against key reuse with a different body; 5xx and timeouts are not cached, so genuine retries are possible.
- **Pre-aggregation:** per-minute counters make dashboards cheap; p95 is estimated from latency buckets.

## Documentation

[DEPLOYMENT.md](DEPLOYMENT.md) · [docs/IMPLEMENTATION_LOG.md](docs/IMPLEMENTATION_LOG.md) · [docs/CONSUMER_AUTH_CHANGES.md](docs/CONSUMER_AUTH_CHANGES.md) · [docs/INTEGRATION_TEST_EVIDENCE.md](docs/INTEGRATION_TEST_EVIDENCE.md) · [docs/RELEASE_V1_READINESS.md](docs/RELEASE_V1_READINESS.md) · [docs/SECRET_ROTATION_CHECKLIST.md](docs/SECRET_ROTATION_CHECKLIST.md) · Kafka: [retry/DLT](docs/KAFKA_CONSUMER_RETRY_DLT.md), [HA connectivity](docs/KAFKA_HA_CONNECTIVITY.md), [producer reliability](docs/KAFKA_PRODUCER_RELIABILITY.md), [topic replication](docs/KAFKA_TOPIC_REPLICATION.md)
