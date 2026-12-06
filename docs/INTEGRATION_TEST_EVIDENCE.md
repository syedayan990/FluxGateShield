# FluxGateShield — Integration Test Evidence

Environment (isolated, test only): API-Management `http://127.0.0.1:18081` (DB `Flux_Gate_Shield_ReleaseV1_Test`),
Smart Gateway `http://127.0.0.1:18080` (Redis DB 15, Kafka `localhost:9092` topic `gateway-configuration-events-releasev1-test`,
log `C:\fgs-a4-gateway\gateway-a4.log`), HTTPBin `http://127.0.0.1:9000`. Docker stack 8080–8082 and DB
`Flux_Gate_Shield` were not touched. All secrets (passwords, JWTs) redacted; none were printed or stored in plaintext.

Timestamps are local (+05:30), 2026-12-06. Raw machine-readable evidence (no secrets):
`<scratchpad>\a4\`
(`a4-evidence.json` = run 1, `r7-rerun.json`, `auth2.json`, `r8-r9.json`).

Path placeholders: `<backup-root>` = local backup folder outside the repository (file snapshots + `SHA256SUMS.txt`); `<scratchpad>` = local temporary test folder (raw JSON evidence, not part of the repository).

---

## A4 — Route update, rate limit (429), Kafka propagation

### Summary

| Test ID | Scenario | Result |
|---|---|---|
| A4-INC1 | PATCH contract misuse (`{"requestsPerMinute":2}` sent to the status endpoint) | **FAIL** (incident) — corrected by A4-R5, retested by A4-R7/R9 |
| A4-AUTH | Obtain TENANT_ADMIN token (replace test tenant admin id 3 → id 4) | **PASS** (setup) |
| A4-R4 | Pre-check: health, route 1 configuration | **PASS** |
| A4-R5 | PUT route 1: RPM 2, active=true, all other fields preserved → v5 | **PASS** |
| A4-R6 | Gateway picks up the change | **PASS** (via Kafka event) |
| A4-R7 | Rate limit 2/min: 404, 404, 429 + gateway JSON body | **PASS** (re-run with fixed harness; run 1 was INCOMPLETE) |
| A4-AUTH2 | Replace tenant admin id 4 → id 5, credential stored DPAPI-encrypted | **PASS** (setup) |
| A4-R8 | Kafka propagation probe (route name change) → v6 | **PASS** — refresh 173 ms after PUT, 56.6 s before next scheduled refresh |
| A4-R9 | Restore route (RPM 120, active, original name) → v7 + forwarded request | **PASS** — X-RateLimit-Limit 120 |

---

### A4-INC1 — FAIL (PATCH contract misuse)

| Field | Value |
|---|---|
| Scenario | Change RPM to 2 by sending `PATCH /api/tenant/route/1` with `{"requestsPerMinute":2}` (sent by the user before this phase) |
| Expected (by the sender) | RPM 2, route stays active |
| Actual | RPM stayed 120, `active` became **false**, `configurationVersion` 3 → 4 (confirmed by A4-R4 GET) |
| Result | **FAIL** — client misuse of the API contract, combined with a silent-default DTO |
| Timestamp | event at 2026-12-06T20:24:31.133 (gateway log) |
| Evidence | Gateway log: `20:24:31.133 … ConfigurationEventConsumer : Gateway configuration change received: {… "changeType":"DEA…` followed by `20:24:31.153 … Gateway configuration refreshed (kafka-event): 0 route(s), 0 consumer(s)`; route GET at 21:11:10 showed `active=false, requestsPerMinute=120, configurationVersion=4, updatedAt=2026-12-06T20:24:29.664399` |
| Root cause | `PATCH /api/tenant/route/{id}` → `TenantRouteController.changeStatus` (`TenantRouteController.java:62-67`) binds `RouteStatusRequest`, whose only field is a primitive `boolean active` (`RouteStatusRequest.java:12-13`; `@NotNull` is ineffective on a primitive). Unknown JSON properties are ignored (Spring Boot default; no Jackson customisation in Management), so `requestsPerMinute` was dropped and `active` defaulted to `false`. `RouteService.changeStatus` (`RouteService.java:148-149`) saved `active=false` and incremented the version. RPM can only be changed with `PUT /api/tenant/route/{id}` and the full `RouteRequest` (field `requestPerMinute`, not `requestsPerMinute`). |
| Corrective action | A4-R5 (full PUT) — PASS |
| Retest result | A4-R5 PASS, A4-R6 PASS, A4-R7 PASS (429 at RPM 2), A4-R9 PASS (restored, RPM 120) |
| Notes | Logged as B3 / B4 in the Bug & Fix Log. |

### A4-AUTH — tenant token setup, run 1 (state change, approved by the user)

| Field | Value |
|---|---|
| Scenario | Get a TENANT_ADMIN token for org 1 without knowing the old tenant password |
| Why replacement | One tenant admin per organization (`OrganizationService.createTenantAdmin` → 409; DB unique key `uk_management_users_organization`). `PUT …/tenant-admin` stores the password unhashed (B1) and would lock the account, so it was not used. No table references `management_users`. |
| Commands | `POST /api/auth/login` (Syed-Ayan, password from `.env`, redacted) → 200 PLATFORM_ADMIN (21:11:09.949) · `DELETE /api/platform/organization/1/tenant-admin` → **204**, removed user id 3 `a3-tenant-20261206182015` (21:11:10.065) · `POST /api/platform/organization/1/tenant-admin` → **201** `{"id":4,"organizationId":1,"username":"a4-tenant-20261206211110","enabled":true}` (21:11:10.295) · tenant login → 200 TENANT_ADMIN, organizationId 1 (21:11:10.408) |
| Result | **PASS** |
| Notes | Password of id 4 was memory-only and discarded at the end of run 1 → replaced again in A4-AUTH2. |

### A4-R4 — Pre-check

| Field | Value |
|---|---|
| Commands | `GET :18081/health`, `GET :18080/health`, `GET /api/tenant/route/1` (tenant JWT redacted), Redis `TTL gateway:rate:1:a3-orders:ip-127.0.0.1` in DB 15 |
| Expected | Both UP; gateway 0 routes (route inactive); route = incident state |
| Actual | Management `{"serviceStatus":"UP","dbStatus":"UP"}`; Gateway `healthStatus UP, routesLoaded 0`; Redis TTL `-2` (no key) |
| Route 1 before | id 1, organizationId 1, routeId `a3-orders`, name `A3 Orders Route Updated`, pathPattern `/a3-org-20261206182015/orders/**`, targetBaseUrl `http://127.0.0.1:9000`, targetPathPrefix `/orders`, requestsPerMinute 120, responseTimeoutMs 3000, idempotencyEnable false, **active false**, **configurationVersion 4**, allowedMethods [POST, GET, PUT], authMode NONE, policies null, headerRules [] |
| Result | **PASS** |
| Timestamp | 2026-12-06T21:11:10.611 |

### A4-R5 — PUT route 1 (RPM 2, active true)

| Field | Value |
|---|---|
| State change | Only `requestPerMinute` 120 → 2 and `active` false → true; every other field copied from A4-R4 GET |
| Command | `PUT /api/tenant/route/1` with full `RouteRequest`: routeId, name, pathPattern, targetBasedUrl, targetPathPrefix, requestPerMinute=2, responseTimeoutMs, idempotencyEnable, active=true, allowedMethods, authMode, jwt* (null), policies (null), headerRules ([]) |
| Expected | 200, requestsPerMinute 2, active true, configurationVersion 5, other fields unchanged |
| Actual | **200**, requestsPerMinute **2**, active **true**, configurationVersion **5**; all other fields identical to A4-R4; updatedAt 2026-12-06T21:11:10.7591844 |
| Result | **PASS** |
| Timestamp | 2026-12-06T21:11:10.617 |

### A4-R6 — Gateway pickup

| Field | Value |
|---|---|
| Expected | Gateway refresh with 1 route; `/health` routesLoaded 1 |
| Actual | Kafka event received 232 ms after the PUT was sent; refresh 31 ms later; `/health` routesLoaded **1** |
| Evidence | `21:11:10.849 … ConfigurationEventConsumer : Gateway configuration change received: {"eventId":"f6a7b9eb-02a0-4de1-ab68-d31b9e2a25b7","eventType":"GATEWAY_CONFIGURATION_CHANGED","changeType":"UPDATE","organizationId":1,"routeId":"a3-orders","configurationVersion":5,"occurredAt":"2026-12-06T21:11:10.7688197"}` · `21:11:10.880 … GatewayConfigurationLoader : Gateway configuration refreshed (kafka-event): 1 route(s), 0 consumer(s)` |
| Source of refresh | **Kafka event** (thread `KafkaListenerEndpointContainer#0-0-C-1`, reason `kafka-event`). Previous scheduled refresh ≈21:11:09.033, next due ≈21:12:09 — the Kafka refresh came ≈58 s earlier. |
| Result | **PASS** |
| Timestamp | 2026-12-06T21:11:10.988 |

### A4-R7 — Rate limit 2/min: 404, 404, 429

**Run 1 (21:11:11) — INCOMPLETE (superseded).** Statuses 404 / 404 / 429, X-RateLimit-Remaining 1 / 0 / 0, Retry-After 60,
gateway log `429 RATE_LIMITED`, Redis counter `3` TTL 59 — all as expected, but the 429 body was not captured
(harness defect, see "Harness notes"). Correlation IDs `a4-rl-1-5594f6a6…`, `a4-rl-2-b3449b42…`, `a4-rl-3-b04903e7…`.

**Run 2 (re-run with fixed harness) — PASS**

| Field | Value |
|---|---|
| Command | 3 × `GET http://127.0.0.1:18080/a3-org-20261206182015/orders/123` with unique `X-Correlation-Id` (no auth needed) |
| Pre-condition | Gateway routesLoaded 1 (route at 2 req/min, v5); Redis key `gateway:rate:1:a3-orders:ip-127.0.0.1` TTL `-2` → previous window expired, no wait needed |
| Expected | #1 404 (HTTPBin) Remaining 1 · #2 404 Remaining 0 · #3 429 gateway JSON `RATE_LIMITED` |

| # | Time | Correlation ID | Status | Limit | Remaining | Retry-After | Content-Type | Gateway log line |
|---|---|---|---|---|---|---|---|---|
| 1 | 21:15:15.882 | a4-rl2-1-37aa407b-e0b6-4ee3-ab08-61539021b543 | **404** | 2 | **1** | – | text/html (HTTPBin "404 Not Found", 147 B) | `21:15:15.843 [a4-rl2-1-…] GET /a3-org-20261206182015/orders/123 -> 404 TARGET_CLIENT_ERROR (66 ms)` |
| 2 | 21:15:15.930 | a4-rl2-2-6e7ae8f5-ed93-4e17-9fdd-fca6bf12c8c1 | **404** | 2 | **0** | – | text/html (HTTPBin, 147 B) | `21:15:15.927 [a4-rl2-2-…] GET /a3-org-20261206182015/orders/123 -> 404 TARGET_CLIENT_ERROR (8 ms)` |
| 3 | 21:15:15.941 | a4-rl2-3-afc613e3-32f2-4246-92ff-fbd7f42417cb | **429** | 2 | **0** | **60** | application/json (192 B) | `21:15:15.938 [a4-rl2-3-…] GET /a3-org-20261206182015/orders/123 -> 429 RATE_LIMITED (3 ms)` |

429 body (exact):
```json
{"status":429,"error":"RATE_LIMITED","message":"Rate limit exceeded, try again later","correlationId":"a4-rl2-3-afc613e3-32f2-4246-92ff-fbd7f42417cb","timestamp":"2026-12-06T21:15:15.9380511"}
```

| Field | Value |
|---|---|
| Redis after (DB 15) | `gateway:rate:1:a3-orders:ip-127.0.0.1` = `3`, TTL `59` |
| Other headers | `X-Correlation-Id` echoed unchanged on all 3; `X-Trace-Id` present on all 3 |
| Result | **PASS** |

### A4-AUTH2 — tenant admin replacement, run 2 (state change, approved by the user)

| Field | Value |
|---|---|
| Guard | `GET /api/platform/organization/1/tenant-admin` → id 4 `a4-tenant-20261206211110` (as expected) |
| Commands | platform admin login (redacted) → 200 · `DELETE /api/platform/organization/1/tenant-admin` → **204** (removed id 4) · `POST /api/platform/organization/1/tenant-admin` → **201** |
| New tenant admin | username **`a4-tenant-20261206211539`**, user id **5**, organizationId 1, enabled true |
| Credential | **credential stored DPAPI-encrypted** (CurrentUser scope) at `C:\fgs-a4-gateway\secrets\tenant-admin.sec` (outside project and OneDrive); written before the user was created; round-trip verified in memory |
| Verification | Tenant login using only the encrypted file → 200, role TENANT_ADMIN, organizationId 1, expireInSeconds 3600 |
| Result | **PASS** |
| Timestamp | 2026-12-06T21:15:39 |
| Notes | Reusable for later phases (e.g. A8). JWT lifetime 3600 s — re-login from the file when it expires. |

### A4-R8 — Kafka propagation probe (harmless name change)

| Field | Value |
|---|---|
| State change | `PUT /api/tenant/route/1`, full `RouteRequest`, only `name` → `A3 Orders Route Kafka Probe` (RPM 2, active true unchanged) |
| Method | Waited for a scheduled refresh, then sent the PUT 3 s later, so a refresh within the next ~57 s can only come from Kafka |
| Expected | 200, v6; gateway logs a Kafka event for v6 and a `kafka-event` refresh well before the next scheduled refresh; no scheduled refresh in between |
| Actual | PUT **200**, configurationVersion **6**, name `A3 Orders Route Kafka Probe`, other fields unchanged |
| Timeline | last scheduled refresh **21:17:09.212** → PUT sent **21:17:12.471** → event received **21:17:12.610** → refresh **21:17:12.644** (**173 ms** after the PUT) → next scheduled refresh was due 21:18:09.212 (**56.6 s later**); scheduled refreshes between PUT and check: **0** |
| Evidence | `21:17:09.212 … [scheduling-1] … Gateway configuration refreshed (scheduled): 1 route(s), 0 consumer(s)` · `21:17:12.610 … [KafkaListenerEndpointContainer#0-0-C-1] … ConfigurationEventConsumer : Gateway configuration change received: {"eventId":"82c45665-1ea3-424f-8d2f-90b80073600a","eventType":"GATEWAY_CONFIGURATION_CHANGED","changeType":"UPDATE","organizationId":1,"routeId":"a3-orders","configurationVersion":6,"occurredAt":"2026-12-06T21:17:12.5119343"}` · `21:17:12.644 … [KafkaListenerEndpointContainer#0-0-C-1] … Gateway configuration refreshed (kafka-event): 1 route(s), 0 consumer(s)` |
| Consumer group (read-only `kafka-consumer-groups.sh --describe`, broker `fluxgateshield-kafka-1`) | Active group `smart-gateway-configuration-releasev1-test-77ee1bac-d8d6-44ea-b58a-7b3ead2b3f60`: topic `gateway-configuration-events-releasev1-test` partition 0, CURRENT-OFFSET 8, LOG-END-OFFSET 8, **LAG 0**, 1 active consumer |
| Result | **PASS** |
| Notes | Three other `…releasev1-test-<uuid>` groups exist with no members and lag 4 — left over from earlier gateway starts (by design each instance uses `<group>-${random.uuid}`); harmless, but they accumulate on the broker. |

### A4-R9 — Restore route

| Field | Value |
|---|---|
| State change | `PUT /api/tenant/route/1`, full `RouteRequest`: `name` → `A3 Orders Route Updated`, `requestPerMinute` → 120, `active` true; all other fields unchanged |
| Expected | 200, v7, RPM 120, active true, original name; gateway refresh; one request forwarded with X-RateLimit-Limit 120 |
| Actual | PUT **200** (21:17:13.055); gateway `21:17:13.135 … Gateway configuration refreshed (kafka-event): 1 route(s), 0 consumer(s)`; `/health` UP, routesLoaded 1 |
| Forward check | `GET /a3-org-20261206182015/orders/123`, X-Correlation-Id `a4-restore-5efa745f-1dda-42cf-9694-f685b2bab4b6` → **404** (HTTPBin), **X-RateLimit-Limit 120**, X-RateLimit-Remaining 119; gateway log `21:17:13.528 [a4-restore-5efa745f-…] GET /a3-org-20261206182015/orders/123 -> 404 TARGET_CLIENT_ERROR (22 ms)`; Redis counter `1`, TTL 59 |
| Final route (GET) | id 1, routeId `a3-orders`, name **`A3 Orders Route Updated`**, pathPattern `/a3-org-20261206182015/orders/**`, targetBaseUrl `http://127.0.0.1:9000`, targetPathPrefix `/orders`, requestsPerMinute **120**, responseTimeoutMs 3000, idempotencyEnable false, active **true**, configurationVersion **7**, allowedMethods [POST, GET, PUT], authMode NONE, policies null, headerRules [], updatedAt 2026-12-06T21:17:13.07036 |
| Result | **PASS** |

---

### Harness notes (test tooling, not product defects)

| Item | Finding |
|---|---|
| H1 — error body capture (A4-R7 run 1) | Windows PowerShell 5.1 `Invoke-WebRequest` **pre-reads error bodies that carry a `Content-Length`** into `$_.ErrorDetails.Message` and leaves the response stream at its end; **chunked** error bodies are not pre-read (stream at position 0, `ErrorDetails` empty). Verified read-only: Management 400 (`Transfer-Encoding: chunked`) → stream position 0, direct read 167 B, ErrorDetails 0 B; Gateway 404 (`Content-Length: 183`) → stream position 183, direct read 0 B, rewound read 183 B, ErrorDetails 183 B. Fix: read `ErrorDetails.Message` first, fall back to the stream rewound to position 0. |
| H1 — A3 impact (correction) | An earlier statement that the A3 helper `Invoke-Fgs` "had the same flaw" was **wrong** and is withdrawn. A3 only received Management error responses, which are chunked; re-running `Invoke-Fgs` verbatim against a Management 400 captured the full body (167 B, `"Request validation failed"`, field errors) — consistent with the A3 tenant-admin 400 evidence. **A3 evidence is not affected.** |
| H2 — one-element log match | In the R8/R9 runner, a single matching log line was unrolled by PowerShell to a string, so `$x[0]` returned one character and the runner aborted **before any PUT** (verified: route still v5, no change events). Fixed with `return ,$m`; re-run passed. |

---

## A5 — Fix B1, B3, B4 (API-Management-Service)

Snapshot of the 5 original files (SHA-256 verified):
`<backup-root>\04-Release-Backups\a5-bugfix-20261206-225357\` (+ `SHA256SUMS.txt`).

| Test ID | Scenario | Expected | Actual | Status | Timestamp |
|---|---|---|---|---|---|
| A5-T1 | `OrganizationServiceTenantAdminUpdateTest` (3 tests, real BCrypt + real HS256 login) | stored value is BCrypt (`$2…`, 60 chars) ≠ password; new password logs in, old → 401; password not in response/log | 3/3 pass | **PASS** (unit) | 2026-12-06 ≈22:57 |
| A5-T2 | `StrictRequestBodyTest` (9 tests, real controllers + validation + `GlobalExceptionHandler`) | PATCH `{}` / `{"active":null}` → 400, service never called; PATCH true/false → 200; unknown field on PATCH/POST/PUT route and tenant-admin → 400 `Unknown field '<name>'`; valid requests 200/201; malformed JSON keeps generic message | 9/9 pass | **PASS** (unit) | 2026-12-06 ≈22:57 |
| A5-T3 | Full module suite `mvnw.cmd -o -B test` | no regressions | 45 run, 0 failures, 0 errors, 1 skipped (pre-existing skip) — BUILD SUCCESS | **PASS** | 2026-12-06 ≈22:57 |
| A5-T4 | Live retest on 18081 (B3 PATCH `{}`, B4 PUT unknown field, B1 password reset + BCrypt check) | — | **NOT RUN** (A5 step 5 skipped by the user's next instruction; 18081 was not restarted with the new JAR) | **PENDING** | — |
| A5-T5 | Fixed code in the Docker stack | images built from fixed source | Docker images rebuilt 2026-12-06 ≈23:05 (`up -d --build`), Management healthy; smoke S2 used it successfully (no B1/B3/B4-specific live call made) | **INCLUDED**, not specifically retested | 2026-12-06 23:05 |

B4 note: `@JsonIgnoreProperties(ignoreUnknown = false)` was tested against the project's Jackson 3.1.7 and does **not** reject
unknown fields while `FAIL_ON_UNKNOWN_PROPERTIES` is disabled (Jackson 3 / Spring Boot default); a per-DTO rejecting
`@JsonAnySetter` is used instead (global Jackson settings unchanged). Console (`console.js`) payloads verified compatible.

---

## Release V1 smoke test — local Docker stack (S1–S8)

Run 2026-12-06 23:05–23:10 (+05:30). Stack: `compose.yaml` profiles apps + ha + monitoring. App images rebuilt with
`docker compose --profile apps --profile ha --profile monitoring up -d --build --no-deps api-management analytics smart-gateway smart-gateway-2 gateway-lb`
(`--no-deps` on purpose: Redis/Kafka not recreated because of the known Redis password drift — see B7).
Test data only: organization id 6 `smoke-20261206230655`, tenant admin id 6 `smoke-tenant-20261206230655` (password memory-only, discarded),
routes id 5 `smoke-rl` (5 req/min) and id 6 `smoke-ha` (1000 req/min), both → `http://host.docker.internal:9000/anything/…` (HTTPBin).
The isolated 18080/18081 instances were left running (user decision). Raw evidence: scratchpad `smoke\smoke-*.json`.

| Test | Scenario | Expected | Actual | Status |
|---|---|---|---|---|
| S1 | All containers healthy | apps/infra healthy | api-management, analytics, smart-gateway, smart-gateway-2, redis, kafka **healthy**; gateway-lb, prometheus, grafana, alertmanager running (no healthcheck defined — verified via HTTP in S3/S7) | **PASS** |
| S2 | Admin login → org → tenant admin → routes | 200/201, both gateways load routes | admin login 200 · org 201 + ACTIVE 200 · tenant admin 201 + login 200 · routes 201/201 (v1) · both gateways `refreshed (kafka-event): 5 route(s)` at 17:36:58.48Z (≈0.1 s after create) | **PASS** |
| S3 | Request via NGINX :8000 reaches upstream | 200, X-RateLimit headers | `GET :8000/smoke-20261206230655/rl/1?probe=s3` → **200**, `X-RateLimit-Limit 5`, `Remaining 4`, `X-Correlation-Id` echoed; HTTPBin echo `url=…/anything/rl/1?probe=s3`, upstream saw the correlation id, `args.probe=s3` | **PASS** |
| S4 | 429 via NGINX | 4 × 200 then 429 | Remaining 3/2/1/0 (200 ×4) then **429**, `Retry-After 57`, body `{"status":429,"error":"RATE_LIMITED","message":"Rate limit exceeded, try again later","correlationId":"smoke-s4-6-e6c7b7ad-93b7-4645-983b-b55599cec209",…}` (counter shared by both gateways via Redis) | **PASS** |
| S5 | Gateway → Kafka → Analytics → MongoDB | org count rises by requests sent | Analytics `/api/analytics/overview` (tenant JWT, org 6): before `totalRequests 0` → after **6** (`successCount 5`, `rateLimitedCount 1`, `routesWithTraffic 1`) | **PASS** |
| S6 | Stop smart-gateway-2, traffic continues, start again | all 200 | baseline 6 × 200 (3/3 split) · gw2 `exited` → 10 × **200**, all served by gw1 (3 requests ≈2.05 s = NGINX connect timeout before `max_fails` marks gw2 down) · gw2 restarted `healthy` → 10 × 200, 5/5 split | **PASS** |
| S7 | Prometheus targets UP, Grafana reachable | all up, 200 | targets analytics, api-management, smart-gateway, smart-gateway-2: **health=up**, no errors · Grafana `/api/health` **200** `{"database":"ok","version":"12.1.0"}` · Alertmanager `/-/healthy` 200 | **PASS** |
| S8 | Rate-limit key uses real client IP (`GATEWAY_FORWARD_HEADERS_STRATEGY=native`) | client IP, not NGINX IP; not spoofable | see table below | **PASS for the production chain (Caddy → NGINX → gateway)**; finding B5 for the local default |

S8 detail (rate-limit key identity from Redis DB 0, `gateway:rate:6:smoke-ha:<identity>`):

| Scenario | Strategy | Client sent XFF | Key identity | Interpretation |
|---|---|---|---|---|
| A1 via NGINX :8000 | none (current `.env`) | – | `ip-172.20.0.8` | NGINX container IP → **all clients share one bucket** |
| A2 via NGINX, spoof | none | 203.0.113.50 | `ip-172.20.0.8` | header ignored |
| B1 via NGINX :8000 | native | – | `ip-172.20.0.1` | real client as seen by Docker (host NAT address; on Docker Desktop the host's 127.0.0.1 is not visible) |
| B2 via NGINX, spoof | native | 203.0.113.50 | `ip-203.0.113.50` | **spoofable when NGINX is the edge** (NGINX appends to client XFF) |
| B3 via Caddy → NGINX | native | – | `ip-172.20.0.1` | real client ✔ |
| B4 via Caddy → NGINX, spoof | native | 203.0.113.50 | `ip-172.20.0.1` | **spoof rejected** — Caddy replaces untrusted XFF ✔ |
| C1 after restore | none | – | `ip-172.20.0.8` | local stack restored to its `.env` setting |

Temporary Caddy (`fgs-s8-caddy`, `--rm`, 127.0.0.1:18090) removed itself after the test. The gateway recreate swapped
container IPs (gw1 .6→.7, gw2 .7→.6) — evidence for B6.

---

## Security verification before deployment (SEC-1 … SEC-6)

Run 2026-12-06 23:36–23:50 (+05:30) on the local Docker stack, test data only: org 6 `smoke-20261206230655`
(tenant admin id 6, password reset during SEC-3, stored DPAPI-encrypted in `C:\fgs-a4-gateway\secrets\smoke-tenant.sec`)
and a new org 7 `smoke2-20261206233700` (tenant admin `smoke2-tenant-20261206233700`, password memory-only, discarded).
Snapshot of every modified file: `<backup-root>\04-Release-Backups\security-20261206-233742\`
(+ `SHA256SUMS.txt`). Raw evidence: scratchpad `sec\sec-live-1.json` (before fix), `sec\sec-live-2.json` (after fix).

| Test | Area | Result |
|---|---|---|
| SEC-1 | SSRF via route targets | **FAIL before fix (critical, B8) → FIXED, PASS after fix** |
| SEC-2 | Gateway API-key authentication | **PASS** (JWT mode not tested live — needs an external issuer/JWKS) |
| SEC-3 | A5 live retest (B1, B3, B4) | **PASS** — closes A5-T4 |
| SEC-4 | Login brute force | **FAIL before fix (B9) → FIXED (approved), live retest PASS** |
| SEC-5 | Unauthenticated endpoints + security headers | **PASS with findings** (B10 mitigated in prod Caddyfile; notes below) |
| SEC-6 | Dependency / image vulnerability scan (Trivy, HIGH/CRITICAL) | **3 HIGH (Java) → FIXED by patch overrides, rescan 0 HIGH/CRITICAL** (B11) |

### SEC-1 — SSRF (server-side request forgery)

**Before the fix (23:36, `sec-live-1.json`):** a tenant created route id 7 `smoke-ssrf` with `targetBasedUrl = http://api-management:8081` → **201**.
`GET http://127.0.0.1:8000/smoke-20261206230655/ssrf/health` → **200** `{"serviceStatus":"UP","dbStatus":"UP",…}` (Management's internal health),
`…/ssrf/actuator/prometheus` → **200, 85 658 bytes** of Management's internal metrics (`application_ready_time_seconds{main_application_class="in.FluxGateShield.Management.ApiManagementServiceApplication"} …`).
Any tenant could reach any service inside the Docker network (Redis/Kafka/MySQL ports, Prometheus, cloud metadata 169.254.169.254) through the public gateway. Route 7 was deactivated immediately.

**Fix (B8):**
- API-Management `Service/TargetUrlPolicy.java` (new): `targetBasedUrl`, `jwtJwksUri` and every policy URL (load-balancing upstreams, canary, blue-green) must be http(s), without user credentials, and every address the host resolves to must be public — loopback, RFC 1918, link-local (incl. 169.254.169.254), any-local, multicast, CGNAT 100.64/10, 0/8, 240/4, IPv6 unique-local fc00::/7 are refused, as are `localhost`, `*.localhost`, `*.local`, `*.internal` and single-label names (Docker service names). Wired in through `RoutePolicyValidator` (`validateTarget`, `url`) and `RouteService.validate`.
- Smart Gateway `Policy/TargetAddressGuard.java` (new), called in `ProxyService.toUri` before **every** forward → 502 `TARGET_UNAVAILABLE` "The route's target address is not allowed" (covers routes stored before the fix and DNS changes after validation).
- Allowlist (exact `host` / `host:port`): `FLUXGATESHIELD_ALLOWED_PRIVATE_TARGETS` → `fluxgateshield.routes.allowed-private-targets` / `gateway.security.allowed-private-targets`; **empty by default** (production). Local `compose.yaml` sets `host.docker.internal:9000` (HTTPBin); `compose.prod.yaml` / `.env.prod.example` pass it through empty.
- Unit tests: `TargetUrlPolicyTest` (32) and `TargetAddressGuardTest` (19). Module suites: Management **77 run, 0 failures** (1 pre-existing skip), Gateway **84 run, 0 failures** (4 pre-existing skips). Images rebuilt (`--no-deps api-management smart-gateway smart-gateway-2`, then `restart gateway-lb`).

**After the fix (23:44, `sec-live-2.json`):**

| Attempt (tenant route create) | Status | Message |
|---|---|---|
| `http://api-management:8081` | 400 | targetBasedUrl must not point to an internal host name (api-management) |
| `http://169.254.169.254/latest/meta-data/` | 400 | …must not point to a private, loopback or link-local address |
| `http://127.0.0.1:8081` | 400 | …private, loopback or link-local address |
| `http://10.0.0.1` | 400 | …private, loopback or link-local address |
| `http://redis:6379` | 400 | …internal host name (redis) |
| `http://[::1]:8081` | 400 | …private, loopback or link-local address |
| `http://localhost:8081` | 400 | …internal host name (localhost) |
| `http://172.20.0.2:8081` (raw Docker IP) | 400 | …private, loopback or link-local address |
| public target + load-balancing upstream `http://mysql:3306` | 400 | Invalid policy - loadBalancing.upstreams.url must not point to an internal host name (mysql) |

Gateway guard (pre-fix route 7 reactivated on purpose, both gateways refreshed): `…/ssrf/health` → **502** `{"error":"TARGET_UNAVAILABLE","message":"The route's target address is not allowed"}`,
`…/ssrf/actuator/prometheus` → **502** same; gateway log `TargetAddressGuard : Route smoke-ssrf (org 6): target host 'api-management' blocked (internal host name)`; route 7 deactivated again (200, active=false).
Allowlist still works: PUT route 5 (`host.docker.internal:9000`) → 200 (v1→v2); `GET :8000/smoke-20261206230655/ha/after-fix` → 200 from HTTPBin.

Residual (accepted for V1): `PATCH …/route/{id}` (status only) does not re-validate the target (the gateway guard blocks it — shown above); the gateway guard relies on the JVM DNS cache (30 s) between check and connect, so a sub-second DNS-rebinding race is theoretically possible; `UpstreamHealthChecker` and JWKS download use URLs that are validated by Management but not re-checked in the gateway. Existing local routes org 1 `orders` → `localhost:8093` and org 5 → `localhost:9000` are now blocked by the gateway (they never worked inside Docker — `localhost` is the gateway container itself).

### SEC-2 — Gateway API-key authentication (23:37)

Setup: org 6 plan + consumer id 1 `smoke-consumer-org6` + API key (`fgs_…`, 47 chars, shown once, memory-only); route id 8 `smoke-key` (`authMode API_KEY`) → HTTPBin; org 7 with its own plan, consumer and key.

| Case (2 requests each) | Expected | Actual |
|---|---|---|
| no `X-API-Key` | 401 | **401 UNAUTHORIZED**, 401 |
| wrong key `fgs_000…` | 401/403 | **401 UNAUTHORIZED**, 401 |
| valid org-6 key | 200 | **200**, 200 (HTTPBin `…/anything/key/validKeyOrg6`) |
| valid key of org 7 on org-6 route | rejected | **403 FORBIDDEN**, 403 |

Upstream did **not** receive the `X-API-Key` header (stripped by the gateway) and received `X-Consumer-Id: 1`, `X-Consumer-Name: smoke-consumer-org6`. **PASS.** JWT/API_KEY_OR_JWT modes not tested live (no OAuth issuer available) — unit tests `ConsumerAuthServiceTest` (8) cover them.

### SEC-3 — A5 live retest (Docker Management with the fixes, 23:36)

| Check | Result |
|---|---|
| B1: platform `PUT /api/platform/organization/6/tenant-admin` (random password P1) | 200; DB `management_users.id=6` hash prefix **`$2a$`, length 60** (read via local mysql client, value never printed) |
| B1: login with P1 | **200** |
| B1: second PUT (P2) → login P2 / login P1 | **200 / 401**; DB prefix `$2a$`, length 60 |
| B3: `PATCH /api/tenant/route/5` with `{}` | **400** `Request validation failed`, `errors.active = must not be null` |
| B4: `PATCH …/route/5` `{"requestsPerMinute":2}` | **400** `Unknown field 'requestsPerMinute'` |
| B4: `PUT …/route/5` full body + `requestsPerMinute` | **400** `Unknown field 'requestsPerMinute'` |
| Side effects | version **1 → 1**, active true, RPM 5 unchanged; **0** gateway configuration events |

**PASS** — A5-T4 closed.

### SEC-4 — Login brute force (23:37) — report only

20 × `POST /api/auth/login` with wrong passwords for `smoke-tenant-20261206230655`: **20 × 401** in **1.9 s** total, **no 429, no delay, no lockout**; the correct password afterwards → **200**. → **B9** (open).
Exposure: in the production layout API-Management (8081) is bound to 127.0.0.1 and reachable only through an SSH tunnel, which limits the attack surface; locally and on any deployment that publishes 8081 it is fully exposed.
Proposed smallest fix: an in-memory limiter (Management runs as one instance and has no Redis today) — max 5 failed logins per `username + client IP` per 15 min and 20 per IP per minute → 429 with `Retry-After`; success resets the username counter; same 401 message for unknown users. A Redis-based variant would add a new dependency to Management and is only needed once Management runs with more than one instance.

**Fix (B9, approved by the user, implemented 2026-12-06 23:53):** snapshot `04-Release-Backups\security-b9-20261206-235251\`.
- `Service/LoginAttemptLimiter.java` (new): fixed windows per `lower(username)|clientIp` (5 / 900 s) and per `clientIp` (20 / 60 s); checked **before** authentication (so a correct password is also refused while blocked); failures counted only for 401 (wrong password **and** unknown user — message unchanged); `recordSuccess` resets the username+IP counter; each map is an LRU capped at 10 000 entries + time expiry (bounded memory). Limits overridable via `fluxgateshield.login.*` properties (defaults as above).
- `Exception/LoginRateLimitedException.java` (new) + handler in `GlobalExceptionHandler` → **429**, header `Retry-After: <seconds>`, normal `ErrorResponse` body `{"status":429,"message":"Too many failed login attempts, try again later",…}`.
- `Controller/AuthenticationController.java`: client IP = `request.getRemoteAddr()` (direct TCP peer; Management has no forward-headers setting, so a client-supplied `X-Forwarded-For` is **not** trusted).
- Tests: `LoginAttemptLimiterTest` (6: 6th attempt blocked with Retry-After 900, block ends after window, case-insensitive username, other IP/user unaffected, success reset, per-IP spray limit, bounded memory) and `LoginRateLimitTest` (4: 429 + Retry-After through controller + handler, correct password while blocked → 429 and service not called, unknown user counted with same 401 message, 403 "organization not active" not counted). Management suite **87 run, 0 failures** (1 pre-existing skip).

**Live retest (Docker Management rebuilt, user `smoke-tenant-20261206230655`, scratchpad `sec\b9-live.json`):**

| Step | Time | Expected | Actual |
|---|---|---|---|
| correct password (baseline) | 23:58:32.687 | 200 | **200** |
| wrong password 1–5 | 23:58:33.052 – .750 | 401 | **401 ×5** `Invalid credentials` |
| wrong password 6 | 23:58:33.791 | 429 + Retry-After | **429**, `Retry-After: 900`, `Too many failed login attempts, try again later` |
| correct password while blocked | 23:58:33.822 | 429 | **429**, `Retry-After: 900` |
| correct password while blocked + spoofed `X-Forwarded-For: 203.0.113.9` | 23:58:33.856 | 429 (XFF not trusted) | **429** |
| correct password after the window (waited 905 s) | 00:13:39.225 | 200 | **200** |

**SEC-4 retest: PASS.**

### SEC-5 — Unauthenticated endpoints and security headers (23:45)

`permitAll` paths (from the three `SecurityConfig` classes):

| Service | Public without auth | Assessment |
|---|---|---|
| API-Management | `GET /actuator/prometheus`, `/health`, `/`, `/index.html`, `/favicon.ico`, `/console`, `/console/**`, `POST /api/auth/login` | OK for a private admin service; `/actuator/prometheus` exposes metrics to anyone who can reach 8081 → prod binds 8081 to 127.0.0.1 only |
| Analytics | `GET /actuator/prometheus`, `GET /actuator/health`, `GET /health` | same; prod binds 8082 to 127.0.0.1 |
| Smart Gateway | everything (`anyRequest().permitAll()`, by design — route policies protect backends) incl. `/actuator/prometheus`, `/actuator/health`, `/health`, `/health/upstreams` | `/actuator/*` already blocked in the prod Caddyfile; **`/health/upstreams` lists backend URLs + circuit-breaker state (keys `<org>:<route>|<backend URL>`) → B10, now also blocked in `deploy/Caddyfile`** (live response today: `{"healthChecks":{},"circuitBreakers":{}}`, empty because no route uses health checks) |

Security headers (live, HTTP):

| Response | X-Content-Type-Options | X-Frame-Options | Cache-Control | HSTS | CSP | Server |
|---|---|---|---|---|---|---|
| gateway via NGINX, proxied route (200) | nosniff | DENY | no-cache, no-store, max-age=0, must-revalidate | – | – | nginx/1.27.5 |
| gateway `/health`, gateway 404 | nosniff | DENY | no-store… | – | – | nginx/1.27.5 |
| Management `/health`, `/console/`, 401 | nosniff | DENY | no-store… | – | – | – |
| Analytics `/health` | nosniff | DENY | no-store… | – | – | – |

Notes: HSTS is added by Caddy in production (`Strict-Transport-Security max-age=31536000; includeSubDomains`) and Caddy removes `Server`; no Content-Security-Policy on the admin console (low — console is not public in prod); Spring Security also sets `Cache-Control: no-store` / `X-Frame-Options: DENY` on **proxied** backend responses, overriding the backends' own caching headers (functional observation, not a vulnerability).

### SEC-6 — Dependency and image vulnerability scan

Tooling: no scanner was available offline (no OWASP dependency-check plugin, no `versions-maven-plugin`, no Trivy image in the local cache).
Trivy (`aquasec/trivy:latest`, image mode via Docker socket, vulnerability DB + Java DB downloaded 2026-12-06 ≈23:47) was used; it scans the
OS packages **and** every JAR inside `app.jar`, which also covers the Maven dependency scan. First run failed with
`context deadline exceeded` (default 5 min timeout while exporting the image on Windows) → rerun with `--timeout 30m --skip-db-update --skip-java-db-update`.
Severity filter HIGH,CRITICAL. Reports: scratchpad `sec\trivy\*.json` (before) and `sec\trivy\after\*.json` (after).

**Before (23:57–23:58, all three app images identical):**

| Image | Base OS (ubuntu 26.04, eclipse-temurin:21-jre) | Java dependencies |
|---|---|---|
| fluxgateshield-api-management | 0 HIGH / 0 CRITICAL | 3 HIGH |
| fluxgateshield-analytics | 0 / 0 | 3 HIGH |
| fluxgateshield-smart-gateway | 0 / 0 | 3 HIGH |

| CVE | Package (transitive via `kafka-clients 4.2.2`) | Installed | Fixed | Title (Trivy) |
|---|---|---|---|---|
| CVE-2026-106451 | at.yawk.lz4:lz4-java | 1.11.2 | **1.11.4** | Arbitrary code execution via insecure temporary file handling |
| CVE-2026-93451 | org.xerial.snappy:snappy-java | 1.1.10.7 | **1.1.10.9** | Buffer overflow via malformed compressed input |
| CVE-2026-108106 | org.xerial.snappy:snappy-java | 1.1.10.7 | **1.1.10.9** | Denial of Service via unbounded memory allocation during decompression |

**Fix (B11, patch-level only):** `<dependencyManagement>` overrides in `API-Management-Service/pom.xml`, `Analytics-Service/pom.xml`,
`Smart-gateway-Service/pom.xml` (snapshot `04-Release-Backups\security-deps-20261207-000452\`): lz4-java **1.11.4**, snappy-java **1.1.10.9**.
Spring Boot stays **4.1.2**, kafka-clients stays **4.2.2**. `mvn dependency:tree` confirms the new versions in all three modules.
Test suites after the change: Management **87/0** (1 skip), Analytics **25/0** (1 skip), Gateway **84/0** (4 skips) — all pre-existing skips.
Images rebuilt (`--no-deps analytics smart-gateway smart-gateway-2`, then `api-management`), `gateway-lb` restarted.

**After (rescan 00:15): `fluxgateshield-api-management` 0, `fluxgateshield-analytics` 0, `fluxgateshield-smart-gateway` 0 HIGH/CRITICAL. SEC-6 PASS.**

Not scanned (accepted for V1): the third-party infrastructure images (kafka, redis, mysql, mongo, nginx, caddy, prometheus,
alertmanager, grafana) — pinned upstream releases, no project code; MEDIUM/LOW findings were out of scope.

Final state 00:15: api-management, analytics, smart-gateway, smart-gateway-2, redis, kafka **healthy**; gateway-lb, prometheus,
grafana, alertmanager running; `GET :8000/smoke-20261206230655/ha/final` → 200, Management `/health` 200, Analytics `/health` 200.

---

## Final live tests T1–T3 (JWT, idempotency, Kafka retry/DLT)

Run 2026-12-07 00:27–00:35 (+05:30) on the local Docker stack, test data only (org 6 `smoke-20261206230655`, org 7
`smoke2-20261206233700`). **No code was changed** (no real bug found) → no snapshot, no rebuild needed. Raw evidence:
scratchpad `t1\t1-result.json`, `t2\t2-result.json`, `t3\t3-result.txt`. No token, key or password was printed or stored.

| Test | Result |
|---|---|
| T1 Gateway JWT auth (JWT + API_KEY_OR_JWT) | **PASS** — all 12 cases as designed; note: `Authorization` IS forwarded upstream (by design, see T1) |
| T2 Idempotency | **PASS** — replay, 422 mismatch, 400 missing key, 409 parallel, 5xx not cached, Redis TTL |
| T3 Kafka retry + DLT (isolated Analytics) | **PASS** — immediate DLT for invalid records, 5 retries × 3 s for transient errors, headers complete, offset committed only after DLT publish |
| T3 Gateway config consumer | **PASS (by design)** — invalid message = reload signal, no DLT record, last good config kept |

### T1 — Gateway JWT authentication

Implementation (`ConsumerAuthService`): Nimbus decoder per route, JWKS via HTTP (3 s timeout), allowed algorithms RS256/384/512, PS256, ES256/384 only
(`none` and HS* rejected), validators: `exp`/`nbf` (60 s skew) + `iss` (`JwtValidators.createDefaultWithIssuer`) + `aud` (if configured);
client claim (default `azp`) must map to a consumer **of the route's organization** (`findByJwtClient(route.organizationId, clientId)`).

Setup (throwaway, scratch folder `scratchpad\t1\`, outside the project): RSA key pairs k1 (issuer) + k2 (attacker) and JWKS (k1 public only)
generated and tokens signed with the installed JDK (`JwtTool.java`, no project dependency); JWKS served by a temporary container
`fgs-jwks` (`caddy:2.10-alpine file-server`, `--rm`, compose network) at `http://fgs-jwks:8080/jwks.json` (fetch from gateway container: 200).
Allowlist: Management recreated with `FLUXGATESHIELD_ALLOWED_PRIVATE_TARGETS=host.docker.internal:9000,fgs-jwks:8080` (shell env override, no .env edit)
at 00:29:30, effective value verified; **restored** at 00:30:29 to `host.docker.internal:9000` (verified, healthy).
Consumers: org 6 consumer 1 `jwtClientId=client-org6`, org 7 consumer 2 `jwtClientId=client-org7` (org-7 tenant admin password reset to a random
memory-only value to get a token). Routes (org 6): id 9 `smoke-jwt` (JWT, iss `https://issuer.fgs-test`, aud `fgs-api`, claim `azp`),
id 10 `smoke-jwtor` (API_KEY_OR_JWT); one new API key for consumer 1 (memory only).

| Case | Expected | Actual |
|---|---|---|
| valid token (k1, azp=client-org6) | 200 | **200**, upstream got `X-Consumer-Id 1 / smoke-consumer-org6` |
| no token | 401 | **401** UNAUTHORIZED, `WWW-Authenticate: Bearer` |
| expired (exp = now-600 s) | 401 | **401** `Jwt expired at …`, `WWW-Authenticate: Bearer error="invalid_token"` |
| wrong issuer | 401 | **401** `The iss claim is not valid` |
| wrong audience | 401 | **401** `The aud claim is not valid` |
| bad signature (signed with k2, kid k1) | 401 | **401** `Signed JWT rejected: Invalid signature` |
| `alg=none` (unsigned) | 401 | **401** `Unsupported algorithm of none` |
| valid signature, azp = client of an **org-7** consumer | rejected | **403** FORBIDDEN `Client 'client-org7' is not registered as a consumer of this API` |
| valid signature, unregistered client | rejected | **403** FORBIDDEN |
| API_KEY_OR_JWT: valid JWT / valid API key / neither | 200 / 200 / 401 | **200 / 200 / 401** (`WWW-Authenticate: ApiKey header="X-API-Key", Bearer`) |
| `Authorization` header forwarded to upstream? | not forwarded (test expectation) | **forwarded** (HTTPBin echo shows `Authorization`); `X-API-Key` is stripped (false) |

Note on the last row: forwarding is the documented design (`Smart Gateway SecurityConfig`: "Authorization headers are forwarded untouched, so backends
can still check their own tokens"). Not changed — **decision for the product owner** (option: strip `Authorization` for `authMode` JWT/API_KEY_OR_JWT
when the backend must not see the client token). Residual (already in SEC-1): the JWKS download is not re-checked by the gateway SSRF guard.

Cleanup (00:30:29): routes 9 + 10 deactivated (200, active=false); `fgs-jwks` stopped and removed; allowlist restored; gateways healthy/healthy.
Left in place: consumer `jwtClientId` mappings (test data); throwaway keys in `scratchpad\t1\keys` (not used anywhere else).

### T2 — Idempotency (route id 11 `smoke-idem`, `idempotencyEnable=true`, POST only, → HTTPBin)

Design (`IdempotencyService`): header `Idempotency-Key` (max 255 chars), POST only; Redis key
`gateway:idem:<orgId>:<routeId>:<callerIdentity>:<key>` (DB 0); `SETNX` IN_PROGRESS lock 120 s → COMPLETED result (status, headers, body) for 24 h;
request hash = SHA-256 of method + path + query + body; same key + different hash → 422; still IN_PROGRESS → 409; missing key → 400;
replay header `Idempotent-Replayed: true`; 5xx / timeouts are not stored (key released).
Upstream-call proof: HTTPBin writes no access log, so proof = the replayed body echoes the ORIGINAL request's correlation id + gateway outcome log.

| Case | Expected | Actual |
|---|---|---|
| POST K1 `{"amount":10}` (cid `t2-a-e3c9ded0`) | forwarded | **200**, gateway `-> 200 SUCCESS (412 ms)`, upstream echo cid `t2-a-…` |
| same POST, same K1, new cid `t2-b-…` | cached, upstream not called | **200**, `Idempotent-Replayed: true`, body **byte-identical**, echoed cid still **`t2-a-…`**, gateway `-> 200 IDEMPOTENT_REPLAY (192 ms)` |
| same K1, body `{"amount":99}` | 422 | **422** `IDEMPOTENCY_MISMATCH` |
| POST without key | 400 (design) | **400** `IDEMPOTENCY_KEY_MISSING` |
| 2 parallel POSTs, same new K2, upstream `/delay/2` | one forwarded | A: **409** `IDEMPOTENCY_CONFLICT` after 89 ms (gateway 11 ms); B: **200** after 2067 ms; gateway log: exactly **1** forwarded (`SUCCESS (2040 ms)`); later retry with K2 → 200 `IDEMPOTENT_REPLAY` (18 ms), echoes B's cid |
| 5xx not cached (`/status/500`, K3 twice) | both forwarded | **500 / 500**, both `TARGET_SERVER_ERROR`, no replay, no Redis key |
| Redis (DB 0) | key + TTL | `gateway:idem:6:smoke-idem:ip-172.20.0.8:t2-k1-e3c9ded0` TTL **86 392 s**, `COMPLETED`, 200; `…:t2-k2-e3c9ded0` TTL 86 397 s, `COMPLETED` |

Observation (not a new bug): locally the caller identity is the NGINX IP (`ip-172.20.0.8`) because `GATEWAY_FORWARD_HEADERS_STRATEGY=none` (B5),
so all clients behind NGINX share one idempotency keyspace per route; production uses `native` behind Caddy (real client IP) and API-key/JWT
consumers are keyed by consumer id. Cleanup: route 11 deactivated (200, active=false); Redis keys expire after 24 h.

### T3 — Kafka retry + DLT at runtime

Safer equivalent used: an **isolated** Analytics container `fgs-t3-analytics` (`--rm`, image `fluxgateshield-analytics:latest`, compose network)
with its own topic `fgs-t3-traffic-test` (+ auto-created `fgs-t3-traffic-test.DLT`, 3 partitions each), own group `fgs-t3-analytics-test`,
a throwaway JWT secret, and `FLUXGATESHIELD_MONGODB_URI=mongodb://host.docker.internal:27999/fgs_t3?serverSelectionTimeoutMS=2000&connectTimeoutMS=2000`
(closed port; the 2 s selection timeout replaces the 30 s default so each attempt fails fast). The stack's `analytics-service` group, topic and MongoDB were not touched.
Error handler under test (`Analytics KafkaConfig`): `FixedBackOff(3000 ms, 5 retries)`, `InvalidTrafficEventException` not retryable,
DLT = `<topic>.DLT` same partition, `setFailIfSendResultIsError(true)`.

| Case | Expected | Actual |
|---|---|---|
| invalid JSON (key `t3-invalid`) | DLT immediately | original p0@0 produced 19:02:51.353Z → DLT p0@0 19:02:51.988Z (**0.6 s**), one log line `Unreadable traffic event, sending to DLT` |
| missing eventId (key `t3-noid`) | DLT immediately | original p1@0 19:02:51.369Z → DLT p1@0 19:02:51.988Z (**0.6 s**), one log line `Traffic event without eventId` |
| valid event, Mongo unreachable (key `t3-valid`) | 5 retries × 3 s, then DLT | original p2@0 19:03:04.086Z → DLT p2@0 19:03:31.244Z = **27.2 s** = 6 attempts × ~2 s + 5 × 3 s backoff; cause `DataAccessResourceFailureException` / `MongoTimeoutException … Connection refused` |
| offset only after DLT publish | uncommitted during retries | during retries (00:33:13): p2 `current=- end=1` (nothing committed); after DLT (00:33:35): p2 `current=1 end=1 lag=0` |
| DLT record content | key/payload + headers | keys `t3-invalid` / `t3-noid` / `t3-valid` and payloads unchanged; headers (decoded read-only with a group-less consumer): `kafka_dlt-original-topic=fgs-t3-traffic-test`, `-original-partition` 0/1/2, `-original-offset` 0/0/0, `-original-timestamp`, `-original-timestamp-type=CreateTime`, `-original-consumer-group=fgs-t3-analytics-test`, `-exception-fqcn`, `-exception-cause-fqcn` (`InvalidTrafficEventException` / `DataAccessResourceFailureException`), `-exception-message`, `-exception-stacktrace` (4–8 KB) |

**Gateway configuration consumer** (isolated 18080 gateway, topic `gateway-configuration-events-releasev1-test`): one record
`this is not a configuration event {{{` (key `t3-garbage`) produced at 00:33:48 → gateway log 00:33:51.806 `Gateway configuration change received: this is not…`
→ 00:33:51.823 `Gateway configuration refreshed (kafka-event)`; `/health` routesLoaded **1 → 1**; forward still works (`GET …/orders/1 -> 404 TARGET_CLIENT_ERROR`, HTTPBin);
`gateway-configuration-events-releasev1-test.DLT` does not exist and gets no record. **By design** the event is only a "something changed" signal and is never
parsed (`ConfigurationEventConsumer`), so a malformed message cannot fail; the DLT handler (unit-tested in `KafkaDeadLetterTest`) only applies to unexpected exceptions.

Cleanup: `fgs-t3-analytics` stopped and removed (`--rm`). **Left on the broker (test artefacts):** topics `fgs-t3-traffic-test`, `fgs-t3-traffic-test.DLT`
(3 records), inactive consumer group `fgs-t3-analytics-test`, and one garbage record on `gateway-configuration-events-releasev1-test`.

Final state 00:35: all app containers healthy, no temporary containers left (`fgs-jwks`, `fgs-t3-analytics`: removed), allowlist `host.docker.internal:9000`
on Management and gateways, `GET :8000/smoke-20261206230655/ha/final2` → 200, gateway `routesLoaded` 6. No new bug → no B12.

---

## Audit fixes — Batch 1 (AUD-1, AUD-2), 2026-12-07 01:20–01:52

Baseline before changes (offline, no clean): Management **87/0** (1 skip), Analytics **25/0** (1 skip), Gateway **84/0** (4 skips); stack healthy, `:8000` → 200.
Snapshot: `<backup-root>\04-Release-Backups\audit-fix-batch1-20261207-013059\` (12 files + `SHA256SUMS.txt`).

### AUD-1 — Production admin bootstrap (P0)
Root cause: `scripts/generate-prod-env.sh` and `.env.prod.example` defaulted the admin username to `admin`, but Flyway V3 seeds only `Syed-Ayan` and
`gateway-service`; `AccountPasswordSync.sync` only logged a warning for a missing account → the seeded admin kept its default password and `admin` could not log in.
Fix:
- `AccountPasswordSync.java`: missing configured admin **or** gateway account + `passwords-required=true` → startup fails with
  `FLUXGATESHIELD_<ADMIN|GATEWAY>_USERNAME names account '<name>', which does not exist - refusing to start …` (no password in the message);
  opt-out (`passwords-required=false`) keeps the old warning.
- `scripts/generate-prod-env.sh`: default username `Syed-Ayan`, prompt explains it must match the seeded account. `.env.prod.example`: `FLUXGATESHIELD_ADMIN_USERNAME=Syed-Ayan` (same trap; file added to the snapshot before editing).
- `DEPLOYMENT.md`: install note, post-deploy check "old default admin password → 401" (+ log check for "Password of account … updated"), troubleshooting row.
Tests (`AccountPasswordSyncTest`, 14 → 16): new `missingAdminAccountAbortsStartupInRequiredMode`, `missingGatewayAccountAbortsStartupInRequiredMode` (message names the variable,
contains no password, nothing saved); existing `missingAccountOnlyWarns` **changed from required=true to opt-out (false)** — in required mode it asserted the bug
itself; its "only warns" assertion now covers the opt-out case. Existing `environmentPasswordsReplaceTheSeededHashes` covers "existing account → synced".
Live: configured accounts exist in `Flux_Gate_Shield` and `Flux_Gate_Shield_ReleaseV1_Test` (checked read-only, values not printed); Docker Management rebuilt →
`Started ApiManagementServiceApplication`, no "does not exist"; admin login 200, tenant login 200.

### AUD-2 — Dev compose files exposed on all interfaces (P1)
Fix: `compose.yaml` — redis 6379, kafka 9092, api-management 8081, analytics 8082, smart-gateway 8080/8443, gateway-lb 8000, prometheus 9090, alertmanager 9093,
grafana 3000 → `127.0.0.1:<port>:<port>`; `compose.kafka-ha.yaml` — 29092/39092/49092 → `127.0.0.1:…`. Container ports, advertised listeners and service names unchanged
(diff vs snapshot shows only these 13 port lines + header). Header "LOCAL DEVELOPMENT ONLY - never run on a server; use compose.prod.yaml" added to all six non-prod
compose files (mongo/mysql/redis HA files already used 127.0.0.1).
Validation: `config --quiet` OK for compose.yaml (apps+ha+monitoring), compose.kafka-ha.yaml, compose.mongo-ha.yaml, compose.redis-ha.yaml, compose.kafka-ha-apps.yaml
(with its documented base files + profile kafka-ha), compose.prod.yaml. compose.mysql-ha.yaml fails interpolation (`MYSQL_HA_ROOT_PASSWORD` not in `.env`) — **pre-existing**:
the untouched snapshot copy fails identically; with a dummy value the file validates.
Live (`--no-deps`, one service at a time, **Redis excluded** because of B7): kafka, api-management (rebuilt), analytics, smart-gateway, gateway-lb, prometheus,
alertmanager, grafana recreated → all bound to `127.0.0.1`.

**Incident during the live apply:** Docker Desktop's `wslrelay` releases the old `127.0.0.1` relay of a removed container asynchronously, so re-binding the
same port immediately failed (`ports are not available … bind: Only one usage of each socket address`). The first attempt left **kafka (≈01:36–01:47) and
api-management (≈01:41–01:47) stopped** in state `Created`; gateway routing kept working with the loaded configuration, Kafka events were not delivered in that window.
Recovered by `docker start` of the already-created containers once the ports were free; the remaining six services were applied one by one with a start retry
(≈10 s each). No data lost (volumes kept). Lesson for later batches: recreate port-bound containers one at a time and retry the start.

Live regression (01:50–01:52): `GET localhost:8000/smoke-20261206230655/ha/batch1` → **200**, `X-RateLimit-Limit 1000`, `Remaining 999`; admin login **200**
(PLATFORM_ADMIN); tenant login **200** (org 6); `GET /api/tenant/route/6` → **200**; localhost: analytics 200, gateway 8080 200, grafana 200, alertmanager 200,
Kafka `localhost:9092` TCP connect OK; Prometheus targets (container-to-container) all **up**; gateway routesLoaded 6; Kafka config event after Kafka recreate:
PATCH route 6 → both gateways `refreshed (kafka-event)` at 20:20:19Z. From the LAN address 192.168.1.6: 9092, 8081, 8082, 8080, 8000, 9090, 9093, 3000 **refused**;
**6379 still reachable** (Redis not recreated — binding configured, applied on the next Redis recreate after B7 is fixed).

Tests after Batch 1: Management **89/0** (1 skip), Analytics **25/0** (1 skip), Gateway **84/0** (4 skips) — no previously passing test fails
(`missingAccountOnlyWarns` intentionally moved to opt-out mode, see AUD-1).

### B7 fix + Redis binding (2026-12-07 02:57–03:06)
`.env` checks (read-only, names/lengths/match only): `REDIS_PASSWORD` == `FLUXGATESHIELD_REDIS_PASSWORD` (len 24, exact) **PASS**; running Redis accepts it (PONG) **PASS**;
`FLUXGATESHIELD_JWT_SECRET` len 64 **PASS**; admin + gateway accounts exist in `Flux_Gate_Shield` **PASS**; `.env` vs `.env.example`: all present once, no placeholder —
except **`MYSQL_HA_ROOT_PASSWORD` missing: known pre-existing gap**, used only by the unused MySQL HA experiment (`compose.mysql-ha.yaml`), accepted by the user, not added.
Weak-password notes (names only): `FLUXGATESHIELD_DB_PASSWORD` length < 16 (local only); `REDIS_PASSWORD` = `FLUXGATESHIELD_REDIS_PASSWORD` (intended by the B7 fix).
Recreate (`docker compose up -d --no-deps redis`, 03:05:13): started on the first attempt (no bind race), healthy 03:05:30, binding `127.0.0.1:6379`, same volume
`fluxgateshield_redis-data` (container 391c78817495 → 47a998b6f7a4), data kept (db0 2 keys = both T2 idempotency keys); PING with the configured password PONG, without → WRONGPASS.
Verification: 8 × `GET :8000/smoke-20261206230655/ha/b7-N` → 8 × 200 (4 per gateway), `X-RateLimit-Limit 1000`, Remaining 999 → 992, 0 `POLICY_UNAVAILABLE`, 0 "Rate limiting failed";
isolated 18080 gateway (Redis DB 15) still rate-limits; `192.168.1.6:6379` **refused**, `127.0.0.1:6379` connected. **B7 Fixed; AUD-2 now complete.**

---

## Audit fixes — Batch 2 (AUD-3 … AUD-6), 2026-12-07 03:07–03:20

Snapshot: `<backup-root>\04-Release-Backups\audit-fix-batch2-20261207-030731\` (6 files + `SHA256SUMS.txt`).
Before: Management 89/0, Analytics 25/0, Gateway 84/0. After: Management **89/0** (1 skip), Analytics **25/0** (1 skip), Gateway **95/0** (4 skips; +11 new).
Live apply one container at a time: gateway images built, `smart-gateway-2` recreated → healthy (03:16:29), `smart-gateway` recreated → healthy (03:16:59, no bind race),
`gateway-lb` restarted (config inside the container verified). Redis, Kafka, Management, Analytics, monitoring untouched.

### AUD-3 — NGINX retried application errors
Root cause: `proxy_next_upstream error timeout http_502 http_503` re-sent a request to the second gateway when the first one answered 502/503 — but those answers
come from the gateway itself (upstream error / policy result) after it had already called the upstream and counted the rate limit.
Fix: `ha/nginx.conf` and `deploy/nginx.prod.conf` → `proxy_next_upstream error timeout;` (comment added, nothing else changed); `nginx -t` OK for both.
Live (route id 12 `smoke-retry`, org 6, GET → HTTPBin, prefix `/`; one request each, correlation id counted in both gateway logs, Redis counter `gateway:rate:6:smoke-retry:ip-172.20.0.8`):

| Request | Before fix | After fix |
|---|---|---|
| `/status/502` | 502, handled by **2** gateways, counter **+2** | 502, handled by **1** gateway, counter **+1** |
| `/status/503` | 503, **2** gateways, **+2** | 503, **1** gateway, **+1** |
| `/anything/ok` | 200, 1 gateway, +1 | 200, 1 gateway, +1 |

Failover still works (connection errors are retried): `smart-gateway-2` stopped 03:17:37 → 8/8 requests via :8000 = 200 → started again, healthy 03:18:05.

### AUD-4 — Gateway /health always UP
Fix: `HealthController.health()` → `healthStatus "DOWN"` + **HTTP 503** while `lastSuccessfulRefresh == null`, otherwise `"UP"` + 200 (stays UP after later failed refreshes —
last good config kept); not based on the route count; JSON fields unchanged. Tests `HealthControllerTest` (3): DOWN/503 before first refresh, UP/200 with 0 routes after a refresh, UP with routes.
Live: throwaway gateway `fgs-aud4-gw` (`--rm`, new image, Management + Kafka pointed at closed ports) → `/health` **503**
`{"healthStatus":"DOWN","routesLoaded":0,"lastConfigRefresh":null}`, Docker-style `curl -fs` check **fails**, log `refresh (startup) failed, keeping 0 existing route(s)`; container removed.
Recreated stack gateways: healthy (Docker healthcheck passes after the startup refresh), `GET :8000/health` → 200 `UP`, routesLoaded 7, fields unchanged.
Console note: the status lamps use `response.ok` (DOWN shows red, correct); the System-health page shows "Not reachable" instead of "not loaded yet" while a gateway is DOWN (display only).

### AUD-5 — Config topic replayed on every restart
Finding check: **already implemented** — `ConfigurationEventConsumer` uses `properties = "auto.offset.reset=latest"` and a fresh group `…-${random.uuid}` per instance;
the global `earliest` (kept for Analytics) does not apply to this listener. No code change; new test `ConfigurationListenerOffsetTest` locks both settings.
Live: both recreated gateways logged **0** `change received` lines at startup (only `refreshed (startup): 7 route(s)`); a later change still arrives via Kafka:
PATCH route 12 active=false → `refreshed (kafka-event): 6 routes` on smart-gateway-1 (21:49:48.542Z) and smart-gateway-2 (21:49:48.510Z).

### AUD-6 — Empty / null Management response wiped all routes
Root cause: `ManagementApiClient.requestRoutes()/requestConsumers()` returned `List.of()` for a null body → `RouteRegistry.replaceAll([])` removed every route.
Fix: null body → `IllegalStateException("Management returned no route list (empty or null response body)")` (same for consumers); the loader already catches it and keeps
the last good configuration; a real JSON `[]` is still valid. Tests: `ManagementApiClientTest` (5, real `RestClient` against a local JDK `HttpServer`): empty body → failure,
JSON `null` → failure, `[]` → empty list, route list parsed, consumers empty → failure / `[]` valid; `GatewayConfigurationLoaderTest` (2): failure keeps 2 routes, `[]` empties registry.
Live: not reproducible safely (would need Management to return an empty body) — covered by the real-HTTP tests above; normal refreshes verified (startup 7 routes, Kafka 6 routes).

Live regression (03:19–03:20): `GET :8000/smoke-20261206230655/ha/batch2` → **200**, `X-RateLimit-Limit 1000`, `Remaining 999`; admin login **200**; tenant login **200**;
`GET /api/tenant/route/6` → **200**; gateway `/health` UP; all containers healthy/running. Test data change: route 12 `smoke-retry` created (03:09) and deactivated (03:19).

---

## Audit fixes — Batch 3 (AUD-7 … AUD-12, + B12), 2026-12-07 03:22–03:44

Snapshot: `<backup-root>\04-Release-Backups\audit-fix-batch3-20261207-032619\` (19 files + `SHA256SUMS.txt`).
**Process deviation:** `RoutePolicyValidator.java` was edited before it was snapshotted; its pre-edit content was reconstructed by removing the two purely additive AUD-9
insertions and stored as `…\RoutePolicyValidator.java.RECONSTRUCTED` (+ `RECONSTRUCTED-NOTE.txt`) — not a byte-verified original (pre-SSRF original is in `security-20261206-233742`).
Before: Management 89/0, Analytics 25/0, Gateway 95/0. After: Management **129/0** (1 skip, +40), Analytics **30/0** (1 skip, +5), Gateway **95/0** (4 skips).
Live apply one at a time: analytics rebuilt → healthy 03:38:22; api-management rebuilt → healthy 03:39:19 (no bind races). Gateways/NGINX unchanged (no gateway code change).

**Console compatibility check (before any DTO change):** every payload `console.js` sends was compared with the DTOs — organization `{name,slug}`, org status `{status}`,
tenant organization `{name}`, plan `{name,description,requestsPerMinute,requestsPerDay,requestsPerMonth}`, consumer `{name,description,planId,jwtClientId,enabled}`,
API key `{label,expiresInDays}`, route (always includes `authMode`: `source.authMode || "NONE"` / `"NONE"` for new routes), header-rule rows `{direction,action,headerName,headerValue}`
(response-only `id` dropped by destructuring), upstream rows `{url,weight}`, transform rules (per action `field/value`, `field`, `field/newName`, `pattern/replacement`),
all `POLICY_DEFAULTS` / `POLICY_SECTIONS` paths → **no mismatch, no console change needed**.

### AUD-7 — Missing authMode silently became NONE
Root cause: `RouteRequest.authMode` defaulted to `"NONE"` (a forgotten field created a public route). Fix: default removed; `RouteService.validate` → 400
`authMode is required (NONE, API_KEY, JWT, API_KEY_OR_JWT)` for missing/blank; explicit `NONE` unchanged; stored routes untouched (`parseAuthMode` still maps a stored null to NONE).
Tests `RouteServiceAuthModeAndCreatedAtTest` (null / "" / "   " → 400, NONE → created). Live: missing → **400** message as above, blank → **400**, `NONE` → **201** (route id 13 `aud7`, inactive).

### AUD-8 — Tokens of deleted / disabled users stayed valid
Fix: `Config/ActiveUserJwtConverter` (replaces the inline converter in `SecurityConfig`): one JPQL projection on the unique `username` index
(`ManagementUserRepository.findAuthStateByUsername` → `UserAuthState(enabled, role, organizationId)`, no lazy loading in the security filter); 401
`InvalidBearerTokenException` (`Bearer error="invalid_token"`, "The user of this token is no longer active") if the user is missing, disabled, has another role, or —
for TENANT_ADMIN — another organization than the token. Token format and `ROLE_<role>` authority unchanged. Tests `ActiveUserJwtConverterTest` (6).
Live (org 7 test tenant admin, `b3-aud8.json`): token → 200; user disabled → same token **401 invalid_token**, login 401; enabled → new token 200; user deleted → token
**401 invalid_token**; test admin recreated (201); org-6 tenant and platform admin tokens unchanged (200). gateway-service: both gateways refreshed successfully
against the restarted Management (22:09:57Z / 22:10:06Z, 6 routes); one smart-gateway-2 refresh at 22:09:06Z failed **during** the restart (Management healthy 22:09:19Z) and kept its 6 routes.
(A first live run showed a 401 without `invalid_token` — harness bug: PowerShell variables are case-insensitive, `$t7 = $null` also cleared `$T7`, so no token was sent; re-run clean.)

### AUD-9 — Remaining request DTOs ignored unknown fields
Fix: rejecting `@JsonAnySetter` (→ 400 `Unknown field '<name>'`, normal ErrorResponse) in `ConsumerRequest`, `ApiKeyRequest`, `PlanRequest`, `OrganizationRequest`,
`OrganizationStatusRequest`, `TenantOrganizationRequest`, `HeaderRuleRequest` (diff vs snapshot: only 2 imports + the method). `RoutePolicies` + its 15 sections extend the new
`DTOs/Policy/UnknownFieldTracker` which only **records** unknown names (the same classes are read back from the DB by the lenient `RoutePoliciesConverter` — throwing there
would break routes with legacy JSON); `RoutePolicyValidator` (create/update only) rejects them with the full path, e.g. `Unknown field 'policies.cors.sneakyField'`.
`LoginRequest` unchanged. Tests: `StrictRequestBodyAud9Test` (20: every console payload accepted + same payload with an extra field → 400 for plans POST/PUT, consumers POST/PUT,
keys, organization POST/PUT, org status, tenant organization, route with header rule), `RoutePolicyUnknownFieldTest` (9: unknown at 6 nesting levels incl. list items,
full console-style policy accepted, DB read of unknown fields stays lenient and is not re-written with tracker data).
Live: plan + `sneakyField` → **400**; header rule + `sneakyField` → **400**; `policies.cors.sneakyField` → **400**; tenant organization + `slug` → **400** `Unknown field 'slug'`;
valid header rule + WAF policy → **200**.

### B12 (new, found during AUD-9) — CORS origins were SSRF-checked (regression of the B8 fix)
Root cause: B8 put the SSRF check into `RoutePolicyValidator.url()`, which also validates `cors.allowedOrigins` → a browser origin such as `http://localhost:5173`
(the console's own default) was rejected as "internal host name". Fix: `url()` = syntax only (CORS origins), new `target()` = syntax + SSRF for load-balancing upstreams,
canary and blue-green URLs. Test in `RoutePolicyUnknownFieldTest`. Live: CORS origin `http://localhost:5173` → **200**; canary `http://localhost:9000` → **400** (still blocked).

### AUD-10 — Analytics counter undercount after a partial write
Root cause: the request log was inserted first; if the minute upsert then failed, the Kafka retry hit `DuplicateKey` and skipped the counters forever.
Fix: `RequestLog.metricsApplied` — inserted `false` (true when there is no organization), set `true` after the upsert; on DuplicateKey the counters are applied once only if the
stored flag is `false`; `null` (documents before this change) = already applied. Tests `TrafficIngestionServiceTest` (5: normal, duplicate after success, old document without
flag, retry after failed upsert applies exactly once then ignores, event without organization).
Live: org-6 overview (7 days) **identical** before/after the Analytics restart (108 / 76 / 20 / 12 / 1 / 2, 8 routes; 0 errors, no re-application in the log);
5 new requests via :8000 → totalRequests **108 → 113 (+5)**, success 76 → 81 (no double counting).
Residual: if marking the flag fails after a successful upsert, a later redelivery would count once more (much smaller window than the previous permanent undercount).

### AUD-11 — Analytics used the MongoDB root user (production only)
Fix: `deploy/mongo-init/01-analytics-user.js` (runs once on an empty volume) creates `ANALYTICS_MONGO_USERNAME` with `readWrite` on `flux_gate_shield_analytics` only;
`compose.prod.yaml` mounts it into `mongo` (`/docker-entrypoint-initdb.d`, read-only), passes the two variables to `mongo`, and Analytics now uses
`…@mongo:27017/flux_gate_shield_analytics?authSource=flux_gate_shield_analytics`; `generate-prod-env.sh` generates `ANALYTICS_MONGO_USERNAME=fgs_analytics` + random password;
`.env.prod.example` and `DEPLOYMENT.md` (upgrade steps for an existing volume, security bullet) updated. Local dev compose untouched. Root stays for backups/admin.
Validation: `compose.prod.yaml` config OK with `.env.prod.example` and with a freshly generated `.env` (21 variables). Runtime test (throwaway `mongo:7.0`, `--rm`, dummy values,
removed): init log "analytics user created"; app user insert + `createIndex` in its database OK; write to another database and `getUsers()` on admin → **not authorized**.

### AUD-12 — createdAt overwritten on every update
Runtime check first (03:25, route 6): `createdAt` 2026-12-06T17:36:58.336 → **21:55:58.059 after one PUT** (also in the DB) → real bug. Fix: `RouteService.apply()` no longer sets
`createdAt` (set once in `create()`). Test in `RouteServiceAuthModeAndCreatedAtTest`. Live after fix (route 13): createdAt **unchanged** across a PUT (version 1→2).
Note: routes updated before this fix (e.g. test route 6) keep the overwritten value; no data migration done (Flyway V1–V5 untouched).

Live regression (03:43–03:44): `GET :8000/smoke-20261206230655/ha/b3-N` ×5 → **200**, `X-RateLimit-Limit 1000`; admin login **200**; tenant login **200**; `GET /api/tenant/route/6` **200**;
gateway `/health` UP (6 routes); all containers healthy/running; no temporary containers left. Test data: route 13 `aud7` (org 6, inactive), org-7 tenant admin recreated.

---

## Audit fixes — Batch 4 (AUD-13 … AUD-15 + unused imports), 2026-12-07 03:48–04:08

Snapshot: `<backup-root>\04-Release-Backups\audit-fix-batch4-20261207-035000\` (25 files + `SHA256SUMS.txt`, incl. the deleted files and every moved document).
Tests after Batch 4: Management **129/0** (1 skip), Analytics **30/0** (1 skip), Gateway **95/0** (4 skips) — unchanged. Only `api-management` rebuilt (healthy 03:58:24, no bind race).

### AUD-13 — Unused files removed
Reference check (whole repo except `target/`): no code, Dockerfile, compose file or script referenced them; only `.gitignore` entries and one historical line in
`docs/RELEASE_V1_READINESS.md` (left as a record). Removed: root `curl.exe` (0 bytes), root `docker` (0 bytes), `API-Management-Service/HELP.md`, `Analytics-Service/HELP.md`,
`Smart-gateway-Service/HELP.md` (Spring Initializr). Root `.gitignore`: the now pointless `/curl.exe` and `/docker` entries (+ comment) removed.

### Unused imports (files touched during the audit)
Removed only imports whose class name is used nowhere else in the file (a successful compile confirms): `SecurityConfig` (Converter, SimpleGrantedAuthority,
AbstractOAuth2TokenAuthenticationToken, JwtAuthenticationToken, Collections — left over from AUD-8), `ManagementUserRepository` (javax.crypto.spec.OAEPParameterSpec),
`HeaderRuleRequest` (NotNull), `OrganizationStatusRequest` (NotBlank), `RouteStatusRequest` (lombok.Getter), `TenantAdminRequest` (NotNull). Diff vs snapshot: only those import lines.
Note: a first attempt with Git-Bash `grep` converted three CRLF files to LF; detected by the diff check and restored (CR count = line count, only the import line differs).

### AUD-14 — Commented-out dead code removed
`console.js`: lines 1–1736 were a complete commented-out older copy of the console (+ 2 blank lines) → removed (4 570 → 2 832 lines).
`RouteService.java`: two commented-out `gatewayConfigurationEventService.publish(...)` blocks (4 lines) removed. Line endings kept (LF / CRLF).
Proof: SHA-256 of the files with comment-only lines stripped (console.js: comment-only + blank lines) is **identical before and after** (console.js `c7cfbc427ac8f662…`,
RouteService `445a1020339682a0…`); `node --check console.js` OK; the console served by the rebuilt container is byte-identical to the source (`ef6102568656f6c7…`).
Browser check (headless Microsoft Edge driven via the DevTools protocol, `http://localhost:8081/console/`; credentials passed only as process environment, never printed;
screenshots in `<scratchpad>\aud\console-e2e\`): platform admin login → dashboard; organizations list (6 rows); org 6 tenant-admin dialog loads the admin; system health
(3 services); tenant admin login; routes list (9 rows); audit log (32 rows); **route create with policy** (new route `ui-mxcf2b7g`, WAF switched on in the editor → saved,
`#/routes/14`, toast "Route Browser test route created…"); **route edit with policy** (cache switched on → `PUT /api/tenant/route/14` 200; stored: waf=true, cache ttl 30, v2);
consumers + plans page (plan "Smoke plan" shown); API keys dialog (key list + create form); analytics page (KPIs, chart, per-route table).
**13/13 steps PASS, 46 API calls, 0 with status ≥ 400, 0 JS exceptions / console errors.** Route 14 deactivated afterwards.

### AUD-15 — Documentation
- README contradiction fixed: local development = MySQL + MongoDB as local installs, `compose.yaml` runs Redis + Kafka (the non-existent `mongo` service was removed
  from the quick start); production = `compose.prod.yaml` with MySQL + MongoDB in Docker → link to DEPLOYMENT.md.
- Moved to `docs/` (content unchanged, hashes equal): CONSUMER_AUTH_CHANGES, IMPLEMENTATION_LOG, INTEGRATION_TEST_EVIDENCE, KAFKA_CONSUMER_RETRY_DLT, KAFKA_HA_CONNECTIVITY,
  KAFKA_PRODUCER_RELIABILITY, KAFKA_TOPIC_REPLICATION, RELEASE_V1_READINESS, SECRET_ROTATION_CHECKLIST. README.md and DEPLOYMENT.md stay at the root.
- Links updated in README.md (`docs/…`, plus a link to `docs/`); links between the moved KAFKA documents are same-folder and still valid.
- Personal paths replaced by placeholders: this file (`<backup-root>`, `<scratchpad>`, legend added at the top) and the three KAFKA documents (`<local-backup-folder>`); no `C:\Users\…` left in any `.md`.
- Link check: **12 relative links in all `.md` files, 0 broken**.
- Not changed (plain file names in comments, not links): Java Kafka configs, `application.properties` (3), `compose.kafka-ha-apps.yaml`, `TraceContext.java`,
  `ConfigurationEventConsumerTest.java`, `.env.example`, `.env` (must not be edited) — they still name the documents, now located in `docs/`.

Live regression (04:06): `GET :8000/smoke-20261206230655/ha/b4` → **200**, `X-RateLimit-Limit 1000`; admin login **200**; tenant login **200**; `GET /api/tenant/route/6` **200**;
gateway `/health` UP (6 routes after route 14 deactivation); all containers healthy/running; only the user's `fgs-httpbin` upstream container remains among `fgs-*`.

Git dry run (placeholder tree copy, empty files + real `.gitignore` files, `git status --ignored`): **281 files would be committed**, 408 ignored;
committed paths matching `.env`, `target/`, `.idea/`, `*.sec`, keys/keystores, `*.log`, `HELP.md`, `curl.exe`, `docker`: **0** (only `.env.example` and `.env.prod.example`,
placeholders by design); ignored: `.env`, 389 `target/` files, 18 `.idea/` files.

---

## Bug & Fix Log

| ID | Component | Bug | Evidence / location | Impact | Status |
|---|---|---|---|---|---|
| B1 | API-Management — tenant admin | `PUT /api/platform/organization/{organizationId}/tenant-admin` stores the new password **unhashed** | `OrganizationService.updateTenantAdmin`: `user.setPasswordHash(tenantAdminRequest.getPassword())` (no `passwordEncoder.encode`) — create path encodes correctly | Plaintext password in `management_users.password_hash`; that tenant admin can no longer log in (BCrypt match fails) | **Fixed** (A5) — unit A5-T1/A5-T3 PASS; **live SEC-3 PASS** |
| B3 | API-Management — route status | `PATCH /api/tenant/route/{id}` **deactivates the route when `active` is omitted** | `RouteStatusRequest.active` is primitive `boolean` (default `false`); `@NotNull` ineffective; `RouteService.changeStatus` saves it and bumps the version (A4-INC1) | Any PATCH without `active` (or with a misspelled field) silently takes the route offline on all gateways via Kafka | **Fixed** (A5) — unit A5-T2/A5-T3 PASS; **live SEC-3 PASS** |
| B4 | API-Management — route requests | **Unknown JSON fields are silently ignored** in route requests | No `FAIL_ON_UNKNOWN_PROPERTIES` / `@JsonIgnoreProperties(ignoreUnknown=false)`; e.g. `requestsPerMinute` (response name) accepted on requests and dropped (A4-INC1). Request/response names differ: `requestPerMinute`/`requestsPerMinute`, `targetBasedUrl`/`targetBaseUrl` | Client mistakes produce 200 with no effect instead of 400 | **Fixed** (A5) — unit A5-T2/A5-T3 PASS; **live SEC-3 PASS** |
| B8 | API-Management + Gateway — SSRF | Tenants could point routes (and JWKS / load-balancing / canary / blue-green URLs) at internal hosts; proven: Management `/actuator/prometheus` exposed publicly through the gateway | SEC-1 before fix | **Critical**: access to internal services / cloud metadata through the public gateway | **Fixed** — `TargetUrlPolicy` (Management) + `TargetAddressGuard` (gateway), allowlist env; unit 32+19 PASS; **live SEC-1 PASS**. Residual risks listed in SEC-1 |
| B9 | API-Management — login | No throttling / lockout on `POST /api/auth/login` (20 wrong attempts in 1.9 s, all 401, correct login afterwards 200) | SEC-4 | Online password guessing against admin / tenant accounts (prod: only via SSH tunnel) | **Fixed** (approved) — `LoginAttemptLimiter`, 429 + Retry-After; unit 6+4 PASS; **live SEC-4 retest PASS** |
| B10 | Gateway — information exposure | `/health/upstreams` (public on the gateway) lists backend URLs and circuit-breaker state | SEC-5 | Internal topology disclosure once routes use health checks / circuit breakers | **Mitigated in production** — blocked in `deploy/Caddyfile` (validated); still reachable on the local stack :8000/:8080 |
| B11 | All Java services — dependencies | Trivy: lz4-java 1.11.2 (CVE-2026-106451) and snappy-java 1.1.10.7 (CVE-2026-93451, CVE-2026-108106), transitive via kafka-clients | SEC-6 | HIGH: code execution (temp files) / buffer overflow / DoS in compression libraries used by Kafka clients | **Fixed** — patch overrides lz4-java 1.11.4, snappy-java 1.1.10.9 (Boot 4.1.2 unchanged); suites 87/25/84 pass; **rescan 0 HIGH/CRITICAL** |
| B5 | Deployment — client IP | With `GATEWAY_FORWARD_HEADERS_STRATEGY=none` behind NGINX every client gets the NGINX IP (one shared rate-limit bucket); with `native` and NGINX as the edge, client-supplied `X-Forwarded-For` is trusted (spoofable) | S8 A1/B2 | Unfair throttling (none) or rate-limit bypass (native without a header-replacing edge) | **Mitigated in production files**: `native` + Caddy edge (replaces XFF) — verified S8 B3/B4. Local dev stack unchanged (`none`) |
| B6 | Deployment — NGINX upstream DNS | `ha/nginx.conf` resolves `smart-gateway*` only at NGINX start; recreated gateways can get new IPs | S8: IPs swapped after recreate | After a gateway recreate NGINX may send traffic to a wrong/missing IP until NGINX is restarted | **Mitigated in production files**: `deploy/nginx.prod.conf` uses `resolver 127.0.0.11` + `server … resolve` (NGINX ≥ 1.27.3). Local: run `docker compose restart gateway-lb` after recreating gateways |
| B7 | Local environment — Redis password drift | Running local Redis accepts `.env` `FLUXGATESHIELD_REDIS_PASSWORD`, not `.env` `REDIS_PASSWORD` (container started with an older value) | A4 diagnosis | Recreating local Redis would break both Docker gateways (WRONGPASS → 503) | **Fixed** (2026-12-07 03:05) — user aligned `REDIS_PASSWORD` with `FLUXGATESHIELD_REDIS_PASSWORD` (checked: match, len 24, no values printed); only `redis` recreated (`--no-deps`, same volume `fluxgateshield_redis-data`, data kept: db0 2 keys); PING with auth PONG; 8/8 requests via :8000 = 200 with rate-limit headers, 0 POLICY_UNAVAILABLE on both gateways. Production uses ONE variable for both sides |
| AUD-1 | Deployment — admin bootstrap (P0) | Generator/example defaulted the admin username to `admin`; only `Syed-Ayan` is seeded; a missing account only produced a warning | Audit; `AccountPasswordSync.sync`, `generate-prod-env.sh`, `.env.prod.example` | Production admin keeps the seeded default password, configured admin cannot log in | **Fixed** (Batch 1) — startup fails for a missing account in required mode; default `Syed-Ayan`; DEPLOYMENT.md 401 check; tests 16/16; live startup + logins OK |
| AUD-2 | Local dev compose — exposure (P1) | Dev/experiment compose files published Redis, Kafka, Management, Analytics, gateways, NGINX and monitoring on all interfaces | Audit; `compose.yaml`, `compose.kafka-ha.yaml` | Anyone on the same network could reach Redis/Kafka/admin APIs of a developer machine | **Fixed** (Batch 1) — all host ports `127.0.0.1`; "LOCAL DEVELOPMENT ONLY" headers; live: LAN refused on 8 ports; Redis 6379 applied 2026-12-07 03:05 after B7 fix (LAN refused, localhost OK) |
| AUD-3 | NGINX (local + prod) — retries | `proxy_next_upstream … http_502 http_503` re-sent requests that a gateway had already processed | Audit; live before/after on route 12 | Duplicate upstream calls (non-idempotent requests executed twice) and double rate-limit counting | **Fixed** (Batch 2) — `error timeout` only; live: 502/503 handled once, counter +1 (was +2); failover with gw2 stopped 8/8 = 200 |
| AUD-4 | Gateway — health | `/health` always `UP` even before any configuration was loaded | Audit; `HealthController` | Load balancers / Docker healthchecks send traffic to a gateway that answers every request with 404 | **Fixed** (Batch 2) — 503 `DOWN` until first successful refresh; tests 3; live isolated gateway 503 DOWN, stack gateways UP |
| AUD-5 | Gateway — config listener offsets | Audit: config topic replayed on every restart | Code: listener already `auto.offset.reset=latest` + random group | — | **Not a bug (already implemented)** — locked by `ConfigurationListenerOffsetTest`; live: 0 replayed events at startup, Kafka changes still arrive |
| AUD-6 | Gateway — Management client | Null/empty response body became an empty list and wiped all routes / consumers | Audit; `ManagementApiClient` | One bad Management response takes every API offline until the next good refresh | **Fixed** (Batch 2) — null body = failure, last good config kept, `[]` still valid; tests 5 + 2 (real HTTP) |
| AUD-7 | API-Management — routes | Missing/blank `authMode` silently became `NONE` (public route) | Audit; `RouteRequest` default | A forgotten field exposes an API without authentication | **Fixed** (Batch 3) — 400 "authMode is required …"; console always sends it; tests 4; live 400/400/201 |
| AUD-8 | API-Management — auth | Tokens of deleted/disabled users (or moved tenant admins) stayed valid until expiry | Audit; `SecurityConfig` converter | Removed admins keep access for up to the token lifetime | **Fixed** (Batch 3) — `ActiveUserJwtConverter`, one indexed lookup; tests 6; live disable/delete → 401 invalid_token; gateway-service OK |
| AUD-9 | API-Management — request DTOs | Unknown JSON fields ignored in consumer/plan/key/organization/status/tenant-org/header-rule/policy requests | Audit (B4 follow-up) | Client mistakes accepted silently | **Fixed** (Batch 3) — rejecting any-setter; policies via tracker + validator (DB reads stay lenient); console payloads verified; tests 29; live 400s |
| AUD-10 | Analytics — ingestion | Counter upsert failure after log insert → retry skipped as duplicate → permanent undercount | Audit; `TrafficIngestionService` | Wrong analytics numbers after transient Mongo errors | **Fixed** (Batch 3) — `metricsApplied` flag, old docs = applied; tests 5; live numbers identical across restart, +5 for 5 requests |
| AUD-11 | Production — MongoDB | Analytics connected as MongoDB root | Audit; `compose.prod.yaml` | Full database compromise if Analytics is compromised | **Fixed** (Batch 3, prod only) — readWrite-only user via init script; config valid; runtime test on throwaway mongo:7.0 |
| AUD-12 | API-Management — routes | `RouteService.apply()` overwrote `createdAt` on every update | Audit; runtime check: changed in DB after PUT | Wrong creation dates | **Fixed** (Batch 3) — set only in `create()`; test; live createdAt unchanged across PUT |
| B12 | API-Management — policy validation | CORS `allowedOrigins` were SSRF-checked (regression introduced by the B8 fix) → `http://localhost:5173` rejected | Found during AUD-9 console analysis | Console users could not configure local browser origins for CORS | **Fixed** (Batch 3) — SSRF check only for backend URLs (`target()`); test; live 200 / backend localhost still 400 |
| AUD-13 | Repository hygiene | Unused files: root `curl.exe` and `docker` (0 bytes), three Spring Initializr `HELP.md` | Audit; reference check | Noise in the repository | **Fixed** (Batch 4) — removed after a full reference check; `.gitignore` entries cleaned |
| AUD-14 | Console / Management | ~1 740 lines of commented-out code in `console.js` and `RouteService` | Audit | Maintenance confusion, larger download | **Fixed** (Batch 4) — removed; live code proven byte-identical (comment-stripped SHA-256); browser check 13/13, 0 JS errors |
| AUD-15 | Documentation | README contradicted the setup (MySQL/Mongo in Docker, non-existent `mongo` service); personal paths; process docs in the root | Audit | Wrong setup instructions, personal data in docs | **Fixed** (Batch 4) — README corrected, 9 documents moved to `docs/`, links updated (12 checked, 0 broken), personal paths replaced |
