# FluxGateShield — Multi-tenant API Gateway

A small but production-style **API gateway platform** built with Spring Boot 4, Kafka, Redis, MySQL and MongoDB.
Companies (tenants) register their backend APIs as **routes**; the gateway forwards traffic to them and adds
**rate limiting, idempotency, header rules, tracing and analytics** on top.

> **NEW (complete gateway update):** consumer authentication (API key / JWT), per-consumer quotas, CORS, IP filter,
> WAF, load balancing, health checks, circuit breaker, retry, bulkhead, cache, body transforms, canary / blue-green,
> API versioning, streaming, HTTPS / mTLS, Prometheus metrics, alerts and an HA profile.
> All passwords now live in `.env` (copy `.env.example`). **Local development:** MySQL and MongoDB are NOT in Docker (use your local installs); `compose.yaml` runs Redis + Kafka (and optionally the apps). **Production:** `compose.prod.yaml` runs everything incl. MySQL and MongoDB in Docker — see **[DEPLOYMENT.md](DEPLOYMENT.md)**. What changed and why: **[docs/IMPLEMENTATION_LOG.md](docs/IMPLEMENTATION_LOG.md)**,
> consumer auth details: **[docs/CONSUMER_AUTH_CHANGES.md](docs/CONSUMER_AUTH_CHANGES.md)**. Further documents (Kafka, release readiness, secret rotation, test evidence): **[docs/](docs/)**.

```
                         ┌──────────────────────────┐
   Platform / Tenant ───►│  API Management Service  │  :8081   MySQL (routes, orgs, users, audit)
   admin (browser)       │  CRUD + JWT login        │
                         └────────────┬─────────────┘
                                      │ Kafka: gateway-configuration-events ("routes changed")
                                      ▼
   API client  ─────────►┌──────────────────────────┐ ───────► Tenant backend (orders, payments, ...)
   (app, curl)           │   Smart Gateway Service  │  :8080
                         │  route → method → rate   │◄──────── Redis (rate-limit counters,
                         │  limit → idempotency →   │           idempotency keys)
                         │  headers → proxy         │
                         └────────────┬─────────────┘
                                      │ Kafka: gateway-traffic-events (1 event per request)
                                      ▼
                         ┌──────────────────────────┐
   Admin (browser) ─────►│    Analytics Service     │  :8082   MongoDB (request_logs,
   dashboard + JWT       │  KPIs, charts, logs      │                   route_metrics_minute)
                         └──────────────────────────┘
```

## Services

| Service | Port | Responsibility | Storage |
|---|---|---|---|
| **API-Management-Service** | 8081 | Organizations, tenant admins, routes, versions, audit log, JWT login. Publishes a Kafka event after every route change. | MySQL (Flyway migrations) |
| **Smart-gateway-Service** | 8080 | Receives ALL client traffic, applies the route policies and forwards to the tenant's backend. Publishes one traffic event per request. | Redis |
| **Analytics-Service** | 8082 | Consumes traffic events, stores logs + per-minute metrics, serves the analytics API and dashboard. | MongoDB |

## What happens to one request (Smart Gateway)

`GatewayService.handle()` runs these steps; any step can stop the request with a `GatewayPolicyException`:

| # | Step | Class | Stops with |
|---|---|---|---|
| 1 | Find the most specific active route for the path | `RouteRegistry` | 404 `ROUTE_NOT_FOUND` |
| 2 | Check the HTTP method is allowed | `GatewayService` | 405 `METHOD_NOT_ALLOWED` (+ `Allow` header) |
| 3 | Rate limit per org + route + client IP (Redis + Lua, 60 s window) | `RateLimitingService` | 429 `RATE_LIMITED` (+ `Retry-After`) |
| 4 | Idempotency for POST (`Idempotency-Key` header, Redis) | `IdempotencyService` | replay / 400 / 409 / 422 |
| 5 | Apply REQUEST header rules, add `X-Forwarded-*`, forward | `HeaderRuleService`, `ProxyService` | 502 `TARGET_UNAVAILABLE`, 504 `TARGET_TIMEOUT` |
| 6 | Apply RESPONSE header rules | `HeaderRuleService` | |
| 7 | Save the answer for idempotent retries (not 5xx) | `IdempotencyService` | |
| 8 | Return the backend's answer + `X-Correlation-Id` + `X-RateLimit-*` | `GatewayService` | |
| ✓ | **Always:** publish a `TrafficEvent` to Kafka (never blocks the request) | `TrafficEventPublisher` | |

URL mapping example:

```
route.pathPattern      = /acme/orders/**
route.targetBaseUrl    = http://localhost:9000
route.targetPathPrefix = /anything/orders

GET http://localhost:8080/acme/orders/42?x=1   ──►   GET http://localhost:9000/anything/orders/42?x=1
```

Every error from the gateway has the same JSON shape:

```json
{ "status": 429, "error": "RATE_LIMITED", "message": "Rate limit exceeded, try again later",
  "correlationId": "5f0c…", "timestamp": "2026-11-26T10:15:30" }
```

## Run it locally

**Requirements:** Java 21+, Maven (or the included `mvnw`), Docker Desktop.

```bash
# 1. infrastructure in Docker: Redis + Kafka (MySQL 8 and MongoDB run as local installs on your PC)
docker compose up -d

# 2. start the services (IntelliJ "Run", or in 3 terminals), in this order:
cd API-Management-Service && ./mvnw spring-boot:run     # :8081
cd Smart-gateway-Service  && ./mvnw spring-boot:run     # :8080
cd Analytics-Service      && ./mvnw spring-boot:run     # :8082

# 3. a demo backend to forward traffic to (echoes every request back as JSON)
docker run -d -p 9000:80 kennethreitz/httpbin
```

Everything in Docker instead (builds the 3 jars inside Docker):

```bash
docker compose --profile apps up -d --build
```

> In Docker the demo backend is not `localhost` for the gateway. Use `targetBasedUrl: "http://host.docker.internal:9000"`.

## End-to-end test with curl

```bash
# 1) platform admin login (password = FLUXGATESHIELD_ADMIN_PASSWORD from your .env; startup fails if it is empty)
PLATFORM=$(curl -s localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"Syed-Ayan","password":"'"$FLUXGATESHIELD_ADMIN_PASSWORD"'"}' | jq -r .token)

# 2) create an organization (starts as PENDING) and activate it
#    (the commands below assume it got id 1 - use the "id" from the response)
curl -s localhost:8081/api/platform/organization -H "Authorization: Bearer $PLATFORM" \
  -H 'Content-Type: application/json' -d '{"name":"Acme Corp","slug":"acme"}'
curl -s -X PATCH localhost:8081/api/platform/organization/1/status -H "Authorization: Bearer $PLATFORM" \
  -H 'Content-Type: application/json' -d '{"status":"ACTIVE"}'

# 3) create its tenant admin and log in as tenant
curl -s localhost:8081/api/platform/organization/1/tenant-admin -H "Authorization: Bearer $PLATFORM" \
  -H 'Content-Type: application/json' -d '{"username":"acme-admin","password":"Acme@12345"}'
TENANT=$(curl -s localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"acme-admin","password":"Acme@12345"}' | jq -r .token)

# 4) register a route (the gateway picks it up within a second via Kafka)
curl -s localhost:8081/api/tenant/route -H "Authorization: Bearer $TENANT" -H 'Content-Type: application/json' -d '{
  "routeId":"orders-v1","name":"Orders API","pathPattern":"/acme/orders/**",
  "targetBasedUrl":"http://localhost:9000","targetPathPrefix":"/anything/orders",
  "requestPerMinute":5,"responseTimeoutMs":3000,"idempotencyEnable":true,"active":true,
  "allowedMethods":["GET","POST"],
  "headerRules":[{"direction":"REQUEST","action":"ADD","headerName":"X-Source","headerValue":"gateway"},
                 {"direction":"RESPONSE","action":"REMOVE","headerName":"Server"}]}'

curl -s localhost:8080/health          # routesLoaded should be 1

# 5) traffic through the gateway
curl -i localhost:8080/acme/orders/42                       # 200, X-RateLimit-Remaining, X-Correlation-Id
for i in 1 2 3 4 5 6; do curl -s -o /dev/null -w '%{http_code}\n' localhost:8080/acme/orders/1; done   # ... 429
curl -i -X DELETE localhost:8080/acme/orders/1              # 405
curl -i localhost:8080/nope                                 # 404

# 6) idempotency: second call returns the SAVED answer with "Idempotent-Replayed: true"
curl -i -X POST localhost:8080/acme/orders -H 'Idempotency-Key: pay-123' -d '{"amount":10}'
curl -i -X POST localhost:8080/acme/orders -H 'Idempotency-Key: pay-123' -d '{"amount":10}'
curl -i -X POST localhost:8080/acme/orders -H 'Idempotency-Key: pay-123' -d '{"amount":99}'   # 422

# 7) analytics
curl -s "localhost:8082/api/analytics/overview?range=1h" -H "Authorization: Bearer $TENANT"
```

Admin console: open **http://localhost:8081/console** and sign in with the platform or tenant admin.
(The older standalone dashboard on http://localhost:8082 still works too.)

## Admin console

One plain HTML/CSS/JS app (`API-Management-Service/src/main/resources/static/console/`) that talks to all three services.

| Role | Pages |
|---|---|
| `PLATFORM_ADMIN` | Overview (all tenants + traffic + service health) · Organizations (create, edit, status, tenant admin, delete) · Analytics (all orgs or one) · System health · Settings |
| `TENANT_ADMIN` | Overview · Routes (create/edit with live URL preview, header rules, on/off switch, version history) · Route tester (what will happen + ready curl / PowerShell commands) · Analytics · Audit log · Organization · System health · Settings |

How it connects: Management is the same origin (no CORS needed). Analytics allows the console origin via
`security.cors.allowed-origins`; the gateway allows it only for `GET /health` (`gateway.console.allowed-origins`).
Service URLs can be changed on the Settings page.

## Analytics API

All endpoints need `Authorization: Bearer <JWT from Management>`.
A `TENANT_ADMIN` always sees only its own organization; a `PLATFORM_ADMIN` can pass `organizationId` (or omit it for all).

| Endpoint | Returns |
|---|---|
| `GET /api/analytics/overview?range=24h` | totals, error rate, avg / p95 / max latency, rate-limited count |
| `GET /api/analytics/timeseries?range=24h&routeId=orders-v1` | chart points (bucket size picked automatically) |
| `GET /api/analytics/routes?range=7d` | per-route table sorted by traffic |
| `GET /api/analytics/logs?range=1h&correlationId=…&outcome=RATE_LIMITED&limit=50` | raw request logs |

`range` accepts `15m`, `1h`, `6h`, `24h`, `7d`, `30d` (max 30 days).

## Data model

**Kafka topics**

| Topic | Producer → Consumer | Payload |
|---|---|---|
| `gateway-configuration-events` | Management → every Gateway instance (unique group per instance = broadcast) | "route X of org Y changed" |
| `gateway-traffic-events` (3 partitions) | Gateway → Analytics (one shared group = load balanced) | `TrafficEvent` |

**Redis keys** (gateway)

| Key | Value | TTL |
|---|---|---|
| `gateway:rate:{orgId}:{routeId}:{clientIp}` | request counter | 60 s |
| `gateway:idem:{orgId}:{routeId}:{Idempotency-Key}` | JSON: `IN_PROGRESS`, or `COMPLETED` + saved response | 2 min / 24 h |

**MongoDB collections** (analytics)

| Collection | One document per | Retention |
|---|---|---|
| `request_logs` | request (`_id` = eventId → duplicates are ignored) | 30 days (TTL index) |
| `route_metrics_minute` | org + route + minute, counters updated with `$inc` | 90 days (TTL index) |

## Configuration

Every value has a sensible default for local development and can be overridden with an environment variable.

| Variable | Used by | Default |
|---|---|---|
| `FLUXGATESHIELD_KAFKA_SERVERS` | all | `localhost:9092` |
| `FLUXGATESHIELD_MANAGEMENT_URL` | gateway | `http://localhost:8081` |
| `FLUXGATESHIELD_REDIS_HOST` / `_PORT` | gateway | `localhost` / `6379` |
| `FLUXGATESHIELD_MONGODB_URI` | analytics | `mongodb://localhost:27017/flux_gate_shield_analytics` |
| `FLUXGATESHIELD_JWT_SECRET` | analytics | same value as `security.jwt.secret` in Management |
| `FLUXGATESHIELD_CORS_ORIGINS` | management / analytics | `http://localhost:8082` / `http://localhost:8081` |
| `FLUXGATESHIELD_CONSOLE_ORIGIN` | gateway | `http://localhost:8081` |
| `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` | management | see `application.properties` |

> **Security note:** before pushing to a public repo, move `spring.datasource.password`,
> `security.jwt.secret` and `management.api.password` out of `application.properties`
> into environment variables (`${ENV_NAME}`), and use a new JWT secret.

## Tests

```bash
./mvnw test                                        # unit tests only, no Docker / DB needed (context tests are skipped)
FLUXGATESHIELD_INTEGRATION_TESTS=true ./mvnw test  # ALSO full Spring context: real MySQL/Mongo/Redis/Kafka + Flyway. Test infra only!
```

## Design decisions (interview notes)

- **Why a custom gateway instead of Spring Cloud Gateway?** To own the full pipeline (multi-tenant routing, per-route policies loaded from a control plane) and understand every step.
- **Control plane vs data plane.** Management (control plane) stores config in MySQL; the gateway (data plane) keeps an in-memory copy and never queries MySQL per request.
- **Config propagation:** Kafka event → immediate reload; plus a 60 s scheduled reload and "keep last good config" so the gateway survives Management or Kafka outages.
- **Rate limiting:** fixed window, atomic via a Redis Lua script, shared by all gateway instances; fails *closed* (503) if Redis is down.
- **Idempotency:** request hash protects against key reuse; 5xx and timeouts are not cached so real retries are possible.
- **Analytics never slows traffic:** fire-and-forget Kafka publish with `max.block.ms=1000`.
- **Pre-aggregation:** per-minute counters with `$inc` make dashboards cheap; p95 is estimated from latency buckets.
- **Exactly-once counting (practically):** event id is the Mongo `_id`, so Kafka redeliveries are ignored.

## Next steps

- API keys per consumer (validate in the gateway, rate limit per key instead of per IP)
- Sliding-window or token-bucket rate limiting
- Circuit breaker per backend (Resilience4j)
- Distributed tracing with Micrometer Tracing + Zipkin
- Testcontainers integration tests for Redis, Kafka and MongoDB
- Alerts when a route's error rate goes above a threshold
