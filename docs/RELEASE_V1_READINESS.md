# FluxGateShield: Release V1 Readiness and Integration Test Handoff

**Date:** 2026-12-06 · **Verdict: READY WITH KNOWN LIMITATIONS** (for integration testing). Not production-ready. No HA claim.

Status words used in this file:
- **UNIT-TESTED**: covered by an automated test that ran and passed offline (no external infrastructure).
- **SOURCE-VERIFIED**: confirmed by reading framework source code; no automated runtime test.
- **IMPLEMENTED**: code/config exists and compiles; **not** integration-tested.
- **EXPERIMENT**: separate compose stack; the apps are **not** wired to it by default.

---

## 1. Current architecture

```
client ──► [gateway-lb: NGINX :8000]  (profile "ha" only)
              │ round robin, retries idempotent requests on 502/503
              ▼
       Smart Gateway :8080 (+ smart-gateway-2 in "ha")   ◄── routes/consumers ── API Management :8081 ──► MySQL (local install)
         │  Redis: rate limit, quota, idempotency, cache       (REST pull every 60 s + Kafka push)        Flyway V1..V5
         │  Kafka: publishes traffic events
         ▼
   tenant backends                Kafka "gateway-traffic-events" ──► Analytics :8082 ──► MongoDB (local install)
                                  Kafka "gateway-configuration-events" (Mgmt ──► all gateways)
                                  "*.DLT" dead-letter topics
Monitoring (profile "monitoring"): Prometheus :9090 → /actuator/prometheus of all 3 apps · Alertmanager :9093 · Grafana :3000
```

| Compose | Profile | Contents |
|---|---|---|
| `compose.yaml` | *(none)* | `redis`, `kafka` (single broker) |
| `compose.yaml` | `apps` | `api-management`, `smart-gateway`, `analytics` (MySQL/Mongo = your local installs via `host.docker.internal`) |
| `compose.yaml` | `ha` | `smart-gateway-2`, `gateway-lb` (NGINX) |
| `compose.yaml` | `monitoring` | `prometheus`, `alertmanager`, `grafana` |
| `compose.kafka-ha.yaml` + `compose.kafka-ha-apps.yaml` | `kafka-ha` | 3-broker Kafka; the apps overlay switches the apps to it (RF 3, min ISR 2) |
| `compose.redis-ha.yaml` / `compose.mongo-ha.yaml` / `compose.mysql-ha.yaml` | `redis-ha` / `mongo-ha` / `mysql-ha` | **EXPERIMENTS: the apps are not connected to them** (no sentinel / replica-set / HA-JDBC config in the apps) |

---

## 2. Implemented features (V1 scope)

**API Management:** platform/tenant admin login (JWT HS256, key rotation via previous secrets) · organizations (PENDING/ACTIVE) · tenant admins · route CRUD with versioning + audit · route policies (auth mode, rate limit, idempotency, cache, CORS, IP filter, WAF, LB/canary, retries, circuit breaker, bulkhead, transformations) · consumers, plans, API keys (hashed) · gateway config API (`/api/gateway/**`, role GATEWAY_SERVICE) · Kafka config-change events after commit · technical account password sync with strict fail-fast · admin console (static).

**Smart Gateway:** route + consumer snapshot loading (startup, Kafka push, 60 s pull, keep-last-good) · path routing · API key / JWT (JWKS) consumer auth · Redis fixed-window rate limit (fail-closed) · per-consumer quotas · idempotency (Redis, request-hash, in-progress lock) · GET response cache · upstream LB, health checks, circuit breaker, retry, bulkhead · traffic events to Kafka (fire-and-forget) · TLS / upstream mTLS profiles.

**Analytics:** Kafka consumption · raw logs (dedupe on `eventId`) + per-minute counters in MongoDB · retry (5 × 3 s) then DLT · invalid events straight to DLT · overview/timeseries/routes/logs API (JWT).

---

## 3. Verified by automated tests (offline, 2026-12-06)

| Service | Passed | Failed | Skipped (not executed) | Covered |
|---|---|---|---|---|
| API-Management | 32 | 0 | 1 | password sync + fail-fast (14), sync before web server opens, real Tomcat (2), error handling → correct 4xx / no leak (7), route delete order (2), Kafka topic + producer config (7) |
| Smart-gateway | 47 | 0 | 1 | config-event consumer (3), route registry (3), target URL (4), consumer auth: API key/JWT logic (8), quota (3), header rules (1), IP filter (4), WAF (4), upstream selector (4), circuit breaker (3), Kafka config/DLT/producer (10) |
| Analytics | 24 | 0 | 1 | traffic event consumer: invalid → DLT (5), DLT/retry classification (8), Kafka config/producer (6), metric totals (2), time range (3) |
| **Total** | **103** | **0** | **3** | |

The 3 skipped tests are the `*ApplicationTests` full-context tests. They are gated by `FLUXGATESHIELD_INTEGRATION_TESTS=true` because they would connect to the **real** MySQL/Mongo/Redis/Kafka and run Flyway. **They were not executed.**

**SOURCE-VERIFIED (no runtime test with a database):** Flyway runs before `AccountPasswordSync`. Spring Boot 4.1.2 registers `FlywayMigrationInitializer` as a database initializer, and `JpaDependsOnDatabaseInitializationDetector` makes the `EntityManagerFactory` depend on it. `spring.jpa.defer-datasource-initialization` is not set. The sync needs the repository, so the migration finishes first.

---

## 4. Implemented but NOT integration-tested

Everything that needs real infrastructure: MySQL + Flyway V1–V5 on a fresh DB · login/JWT end-to-end · route CRUD against MySQL (incl. the **route delete fix**) · gateway ⇄ Management REST + Kafka propagation · Redis rate limiting / idempotency / cache / quotas (no unit tests for `RateLimitingService`, `IdempotencyService`, `ResponseCacheService`) · the full gateway proxy pipeline (`GatewayService`, `ProxyService`) · Analytics MongoDB persistence and dedupe · real retry → DLT flow · NGINX with 2 gateways · Prometheus scraping / Grafana dashboard / alerts · TLS and mTLS profiles · all HA experiments (the Kafka HA docs themselves say "NOT RUNTIME TESTED").

---

## 5. Infrastructure status

| Component | Status |
|---|---|
| Redis (single), Kafka (single) | IMPLEMENTED in `compose.yaml` with healthchecks |
| MySQL, MongoDB | local installs (not in Docker); Mgmt `/health` checks `SELECT 1` |
| NGINX | IMPLEMENTED (`ha/nginx.conf`, profile `ha`) |
| Prometheus / Alertmanager / Grafana | IMPLEMENTED (profile `monitoring`, provisioned datasource + dashboard) |
| Kafka HA | IMPLEMENTED + overlay for apps; NOT RUNTIME TESTED; pre-existing RF-1 topics need manual reassignment (`KAFKA_TOPIC_REPLICATION.md` §3) |
| Redis / Mongo / MySQL HA | EXPERIMENT only; apps not connected |
| Dockerfiles | multi-stage, non-root, only `pom.xml` + `src` copied; `.dockerignore` excludes `.env*`, keys, keystores, `certs/` |

---

## 6. Known limitations

1. **Gateway `/health` always reports UP**, even before the first successful config load (0 routes). It is used by the compose healthcheck and NGINX `depends_on`. A "config loaded" readiness signal is a later-phase item.
2. **Analytics counters can under-count** on partial failure: if MongoDB fails *between* the raw-log insert and the counter upsert, the retry sees the duplicate `eventId` and skips the counters. A fix needs a Mongo transaction (replica set) or per-event markers: later phase.
3. **Route delete removes that route's version history.** The audit record stays. To keep history: a new migration dropping `fk_route_version_route`, plus version numbering that continues when a `routeId` is re-created. Later phase.
4. Routes and consumers are two atomic snapshots swapped one after another: a request in that microsecond window can see new routes with old consumers.
5. Circuit breaker and bulkhead are per gateway instance (in-memory). Rate limit, quota, idempotency and cache are shared via Redis.
6. With NGINX in front, `GATEWAY_FORWARD_HEADERS_STRATEGY=none` (the default) makes all clients share NGINX's IP for per-IP rate limits. `native` is only safe if the gateways are reachable **only** through NGINX. In `compose.yaml` they also publish 8080.
7. Kafka (9092, PLAINTEXT, no auth) and Redis (6379) are published on all interfaces: local-testing setup only.
8. Login timing differs for unknown users vs wrong passwords (user enumeration, minor).
9. JWT secret length is not validated at startup. A secret under 32 bytes would fail every login, now logged as an error.
10. JWT-route tests need a JWKS endpoint (a tenant OAuth server or a mock).
11. Organization slugs `health` / `actuator` collide with the gateway's own endpoints.
12. Per-consumer analytics charts are not built. The data is in `request_logs`.

---

## 7. Security actions still requiring manual execution

See **`SECRET_ROTATION_CHECKLIST.md`**. In short:
- **Rotate the MySQL application password** (it was in plaintext docs). MUST happen before any public deployment.
- Confirm the admin password change took effect (log line + old default rejected).
- Rotate the JWT secret if it was ever the old hard-coded value.
- Set `MYSQL_HA_ROOT_PASSWORD` before using the `mysql-ha` experiment again.
- Change the Grafana admin password in Grafana itself (the env var only applies on first start).
- Change or disable the README demo tenant user if it was created.
- `FLUXGATESHIELD_ACCOUNT_PASSWORDS_REQUIRED` is **not present** in your `.env`. That is fine: the default is `true` (strict). If you want it explicit, add the line yourself.
- Production: dedicated MySQL user (not `root`), real TLS certificate, Kafka/Redis not publicly exposed.

---

## 8. Local integration-testing sequence

Nothing in this sequence deletes data. Never use `down -v` or volume pruning.

1. **Preflight:** local MySQL and MongoDB running; `.env` complete (admin + gateway passwords set, not `change-me`). The DB `Flux_Gate_Shield` exists.
2. **Infra:** `docker compose up -d redis kafka`. Wait until `docker compose ps` shows both healthy.
3. **API-Management** (IntelliJ or `docker compose --profile apps up -d api-management`). Expect in the log: Flyway `V1..V5` validated/applied, then `Password of account ... updated` (first start only), then Tomcat started. `GET :8081/health` → UP.
4. **Smart-gateway**, then **Analytics** (same way). Gateway log: `Gateway logged in to Management Service`, `Gateway configuration refreshed`.
5. **Demo backend** for routes: see README "Run it locally" step 3.
6. Run the test groups in §10 **in order**, A → N. Stop at the first failing group, fix, then continue.
7. Optional later: `docker compose --profile ha up -d` (2nd gateway + NGINX :8000), `--profile monitoring`.
8. Optional automated context tests, **only against throwaway infrastructure**: `FLUXGATESHIELD_INTEGRATION_TESTS=true ./mvnw test`.

---

## 9. Deployment prerequisites (beyond local testing)

All of §7 done · real TLS certificate on the public entry point · Kafka and Redis on a private network with auth · MySQL dedicated user + backups · MongoDB auth · `.env` delivered via a secret store, not files in synced folders · Grafana / Prometheus / Alertmanager not publicly exposed · integration groups A–N passed · decide on limitations 1–3 (§6).

## 10. Remaining blockers

- **For testing:** none known.
- **For public deployment:** the manual rotations in §7 (at least the MySQL password), plus integration groups A–N passing.

---

## 11. Integration test plan (execute group by group)

Every test lists **expected result** and **evidence**. Use `$PLATFORM` / `$TENANT` tokens from the README walkthrough.

### A. Startup and health (P0)
| # | Test | Expected |
|---|---|---|
| A1 | Start Mgmt with a fresh DB | Flyway V1–V5 applied; admin + gateway hashes updated; `/health` UP |
| A2 | Start Mgmt with `FLUXGATESHIELD_ADMIN_PASSWORD` blank (temporary shell env only, **not** `.env`) | Startup aborts with `FLUXGATESHIELD_ADMIN_PASSWORD is empty`; port 8081 never opens |
| A3 | Start gateway, analytics | `/health` UP on 8080/8082; gateway `lastSuccessfulRefresh` set |
| A4 | `/actuator/prometheus` on all three | 200; `/actuator/metrics` on gateway → 404 |

### B. Admin authentication (P0)
| B1 | Login with admin + `.env` password | 200, token, role `PLATFORM_ADMIN` |
| B2 | Login with the old V3/README default | 401 `Invalid credentials` |
| B3 | Wrong password / unknown user | 401, same message |
| B4 | `/api/platform/**` with tenant token; `/api/tenant/**` with platform token; no token | 403 / 403 / 401 |
| B5 | Malformed JSON to `/api/auth/login` | **400** (was 500 before the V1 fix) |

### C. API registration and lifecycle (P0)
| C1 | Create org → activate → tenant admin → tenant login | 201/200 chain as in README |
| C2 | Create route, update route, `GET /api/tenant/route-versions/{routeId}` | versions 1, 2 listed; audit records written |
| C3 | Invalid route (bad pattern / bad policy) | 400 with field errors |
| C4 | **Delete route** | **204** (was 500 before the fix); gateway stops routing it within ~1 s |
| C5 | Re-create the same `routeId` after delete | 201, version 1 |

### D. Gateway route configuration (P0)
| D1 | Create route → call it through `:8080` within ~1 s | proxied 200 (Kafka push) |
| D2 | Stop Kafka, change a route, wait ≤ 60 s | change visible after scheduled refresh |
| D3 | Stop Management, call existing routes | still served (keep-last-good); refresh warnings in log |
| D4 | Restart Management | next refresh succeeds |

### E. JWT and API key authentication (P1)
| E1 | Route `authMode=API_KEY`, no key / wrong key / valid `X-API-Key` | 401 / 401 / 200 with `X-Consumer-*` headers upstream |
| E2 | Revoke the key (`DELETE /api/tenant/consumers/{id}/keys/{keyId}`) | 401 after the next config refresh |
| E3 | Route `authMode=JWT` (needs a JWKS endpoint) | missing/invalid token 401, valid 200 |

### F. Rate limiting (P1)
| F1 | `requestPerMinute=5`, 6 calls in one minute | 5 × 200 with `X-RateLimit-Limit/Remaining`, 6th → 429 |
| F2 | Stop Redis, call a rate-limited route | 503 (fail-closed); start Redis → 200 again |

### G. Idempotency (P1)
| G1 | POST twice with the same `Idempotency-Key` and body | 2nd response replayed, `Idempotent-Replayed: true`, backend hit once |
| G2 | Same key, different body | 422 |
| G3 | Two concurrent requests, same key | one proceeds, the other 409 |
| G4 | Missing key on an idempotency-enabled route | 400 |

### H. Kafka publishing and consumption (P1)
| H1 | Traffic through gateway | events on `gateway-traffic-events` (`kafka-console-consumer`) |
| H2 | Kafka down | gateway traffic unaffected (fire-and-forget), warning logged |

### I. Analytics persistence (P1)
| I1 | After traffic | `/api/analytics/overview`, `/timeseries`, `/routes`, `/logs` show it (tenant JWT) |
| I2 | Same event delivered twice | one `request_logs` doc, counters +1 only |

### J. Retry and DLT (P2)
| J1 | Publish invalid JSON to the traffic topic | goes straight to `gateway-traffic-events.DLT`, no retries |
| J2 | Stop MongoDB, send traffic | 5 retries × 3 s in the log, then DLT; start Mongo → new events OK |

### K. NGINX and multiple gateways (P2, profile `ha`)
| K1 | Calls via `:8000` | alternate between both gateways (logs) |
| K2 | Rate limit across both gateways | shared counter: 6th call 429 regardless of instance |
| K3 | Route change | both gateways updated (each has its own consumer group for config events) |
| K4 | Stop one gateway | GETs keep working; POSTs are not retried by NGINX |

### L. Failure and recovery (P2)
| L1 | Restart each dependency once (MySQL, Mongo, Redis, Kafka) | services recover without restart; note any that do not |
| L2 | Graceful shutdown under load | in-flight requests complete (20 s grace) |

### M. Prometheus and Grafana (P3)
| M1 | Prometheus targets page | all app targets UP |
| M2 | Grafana dashboard | request rate / latency / errors move with traffic |
| M3 | Alert rule fires (e.g. stop a target) | alert visible in Alertmanager |

### N. Security regression (P3)
| N1 | Search the repo for `.env` values (without printing) | none found |
| N2 | `git status --ignored` after `git init` | `.env`, `target/`, keys, `curl.exe`, `docker` ignored; `.env.example` tracked |
