# Consumer authentication + per-consumer quotas (plans)

Is change se FluxGateShield mein do nayi cheezein aayi hain:

1. **Consumer authentication**: route par chuno ki caller kaise pehchana jaye:
   `NONE` (pehle jaisa), `API_KEY` (header `X-API-Key`), `JWT` (OAuth 2 access token, JWKS se verify) ya `API_KEY_OR_JWT`.
2. **Per-consumer quotas / plans**: har tenant apne plans banata hai (jaise FREE = 60/min, 1 000/day).
   Har consumer ek plan par hota hai. Gateway Redis mein minute/day/month ke counters rakhta hai, aur ye counters saare gateway instances share karte hain.

```
Request ─► route match ─► method check ─► [NEW] who is calling? (API key / JWT)
        ─► route rate limit (ab per consumer, open route par per IP)
        ─► [NEW] plan quota (minute / day / month)
        ─► idempotency (ab per consumer scoped) ─► headers ─► backend
```

| Response | Kab |
|---|---|
| 401 `UNAUTHORIZED` | key / token nahi bheja, galat hai ya expire ho gaya (`WWW-Authenticate` header ke saath) |
| 403 `FORBIDDEN` | key doosri organization ki hai, ya token ka client registered consumer nahi hai |
| 429 `QUOTA_EXCEEDED` | plan ka quota khatam (`Retry-After` + `X-Quota-*` headers) |
| 429 `RATE_LIMITED` | route ka per-minute limit (pehle jaisa, ab per consumer) |
| 503 `POLICY_UNAVAILABLE` | Redis down, ya OAuth server ki JWKS download nahi hui |

Backend ko extra headers milte hain: `X-Consumer-Id`, `X-Consumer-Name`, `X-Consumer-Plan`.
Client agar ye headers khud bheje to gateway unhe hata deta hai, isliye inhe fake nahi kiya ja sakta.
API key backend tak forward **nahi** hoti.

---

## Kaha kaha kya badla

### API-Management-Service

| File | Change |
|---|---|
| `db/migration/V4__consumers_plans_api_keys.sql` | **NEW** tables: `consumer_plans`, `api_consumers`, `api_keys`, aur `api_routes` mein 5 nayi columns (`auth_mode`, `jwt_*`) |
| `Entity/ConsumerPlan.java`, `ApiConsumer.java`, `ApiKey.java`, `ApiKeyStatus.java`, `RouteAuthMode.java` | **NEW** |
| `Entity/ApiRoutes.java` | `authMode` + `jwtIssuer`, `jwtJwksUri`, `jwtAudience`, `jwtClientClaim` |
| `Repository/ConsumerPlanRepository.java`, `ApiConsumerRepository.java`, `ApiKeyRepository.java` | **NEW** |
| `DTOs/RequestDto/PlanRequest.java`, `ConsumerRequest.java`, `ApiKeyRequest.java` | **NEW** |
| `DTOs/ResponseDto/PlanResponse.java`, `ConsumerResponse.java`, `ApiKeyResponse.java`, `ApiKeyCreatedResponse.java`, `GatewayConsumerResponse.java` | **NEW** |
| `DTOs/RequestDto/RouteRequest.java`, `DTOs/ResponseDto/RouteResponse.java` | auth fields (purane clients `authMode` na bhejein to default `NONE` lagta hai) |
| `Service/ConsumerService.java` | **NEW**: plans / consumers / keys CRUD, key generation (`fgs_` + 256-bit random), SHA-256 hash, gateway export, Kafka event |
| `Service/RouteService.java` | `authMode` parse aur validate karna (JWT ke liye issuer aur JWKS URL zaroori), `apply()` mein save |
| `Service/AuditService.java` | **BUG FIX**: record banta tha par kabhi save nahi hota tha (aur `created_at` set nahi hota tha). Isliye Audit log page khali rehta tha |
| `Controller/TenantConsumerController.java` | **NEW**: `/api/tenant/plans`, `/api/tenant/consumers`, `/api/tenant/consumers/{id}/keys` |
| `Controller/GatewayConsumerController.java` | **NEW**: `GET /api/gateway/consumers` (role GATEWAY_SERVICE) |
| `static/console/console.js` | naya menu **Consumers & keys** (plans, consumers, keys banana/revoke), route form mein **Authentication** section, route tester mein auth header, nayi outcomes |

`SecurityConfig` mein kuch nahi badla: `/api/tenant/**` = TENANT_ADMIN aur `/api/gateway/**` = GATEWAY_SERVICE pehle se hain.

### Smart-gateway-Service

| File | Change |
|---|---|
| `DTOs/GatewayConsumer.java` | **NEW**: Management se aane wala consumer (plan limits + key hashes) |
| `DTOs/GatewayRoute.java` | auth fields |
| `DTOs/TrafficEvent.java` | `consumerId`, `consumerName` |
| `Model/AuthenticatedConsumer.java`, `Model/QuotaResult.java` | **NEW** |
| `Model/GatewayOutcome.java` | `UNAUTHORIZED`, `FORBIDDEN`, `QUOTA_EXCEEDED` |
| `Model/GatewayExchange.java` | `consumer` field |
| `Service/ConsumerRegistry.java` | **NEW**: in-memory table, `keyHash -> consumer` aur `orgId:clientId -> consumer`, atomic swap |
| `Service/ConsumerAuthService.java` | **NEW**: API key check (hash compare, expiry, organization check), JWT check (NimbusJwtDecoder + JWKS, `iss` / `exp` / `aud`, client-id claim se consumer) |
| `Service/QuotaService.java` | **NEW**: Redis Lua. Pehle teeno windows check karta hai, phir increment, sab atomically. Blocked request koi counter nahi badhati |
| `Service/GatewayService.java` | pipeline mein step 2a (auth) + 3a (quota), consumer headers, per-consumer rate limit + idempotency |
| `Service/RateLimitingService.java` | key ab `callerIdentity` se banti hai (`c<id>` ya `ip-<ip>`) |
| `Service/IdempotencyService.java` | Redis key mein `callerIdentity`: do consumers ek doosre ka saved response nahi dekh sakte |
| `Service/GatewayConfigurationLoader.java` | routes **aur** consumers dono fetch karke ek saath swap |
| `Client/ManagementApiClient.java` | `fetchConsumers()` |
| `Service/TrafficEventPublisher.java` | `consumerId` / `consumerName` event mein |
| `application.properties` | `gateway.auth.jwks-timeout-ms = 3000` |
| `test/.../ConsumerAuthServiceTest.java`, `QuotaServiceTest.java` | **NEW** unit tests |

### Analytics-Service

| File | Change |
|---|---|
| `Event/TrafficEvent.java`, `Document/RequestLog.java` | `consumerId`, `consumerName` |
| `Service/TrafficIngestionService.java` | in fields ko `request_logs` mein save karna |
| `Config/MongoIndexInitializer.java` | index `consumer_time` (consumerId + timestamp) |

---

## Kaise test karein (step by step)

1. **Management restart karo**: Flyway `V4` khud chalega. Log mein `Migrating schema ... to version "4"` dikhna chahiye.
2. **Gateway restart karo**: log mein `Gateway configuration refreshed (startup): N route(s), 0 consumer(s)`.
3. Console mein TENANT_ADMIN se login karo. Menu **Consumers & keys** mein:
   1. **+ New plan**: `FREE`, per minute `5`, per day `20`.
   2. **+ New consumer**: `test-app`, plan FREE. Iske baad key wala dialog khulega.
   3. **+ Create new key**: key copy kar lo (`fgs_...`). Ye dobara nahi dikhegi.
4. **Routes > Edit** karke Authentication = `API key` set karo aur save karo.
5. Test karo:

```bash
# 401 - key nahi
curl -i http://localhost:8080/<slug>/orders/1

# 200 - sahi key; response mein X-Quota-Remaining-Minute / -Day headers
curl -i http://localhost:8080/<slug>/orders/1 -H "X-API-Key: fgs_xxxxxxxx"

# 6 baar jaldi bhejo -> 6th par 429 QUOTA_EXCEEDED + Retry-After
for i in 1 2 3 4 5 6; do curl -s -o /dev/null -w "%{http_code} " http://localhost:8080/<slug>/orders/1 -H "X-API-Key: fgs_xxxxxxxx"; done
```

PowerShell 7 mein:

```powershell
1..6 | % { (Invoke-WebRequest -SkipHttpErrorCheck http://localhost:8080/<slug>/orders/1 -Headers @{ "X-API-Key" = "fgs_xxx" }).StatusCode }
```

6. Console mein key **Revoke** karo. 1 second ke andar (Kafka event se) usi key par 401 aana chahiye.
7. Redis mein counters dekho: `redis-cli --scan --pattern "gateway:quota:*"`.

### Same cheez API se (bina console)

```bash
TOKEN=$(curl -s localhost:8081/api/auth/login -H "Content-Type: application/json" \
  -d '{"username":"<tenant-admin>","password":"<password>"}' | jq -r .token)

curl -s localhost:8081/api/tenant/plans -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"FREE","requestsPerMinute":5,"requestsPerDay":20}'
curl -s localhost:8081/api/tenant/consumers -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"test-app","planId":1}'
curl -s -X POST localhost:8081/api/tenant/consumers/1/keys -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"label":"laptop"}'          # response.apiKey = the secret, ONLY now
```

### JWT (OAuth) route, example Keycloak ke saath

- Route: Authentication = `JWT`
  - Issuer = `http://localhost:8180/realms/acme`
  - JWKS URL = `http://localhost:8180/realms/acme/protocol/openid-connect/certs`
  - Client id claim = `azp`
- Consumer: **JWT client id** = Keycloak ke client ka naam (jaise `mobile-app`)
- Token lo (client credentials) aur `Authorization: Bearer <token>` ke saath gateway call karo.
- Claim ka naam provider ke hisaab se: Keycloak / Auth0 = `azp`, Okta = `cid`, kuch aur = `client_id`.

---

## Dhyan rakhne wali baatein

- **Compile nahi kiya gaya.** Ye code Maven Central ke bina likha gaya hai, isliye Java ka sirf syntax check hua hai. Pehli baar IntelliJ mein `mvn clean verify` chalao. Koi compile error aaye to bhejo.
- **Kya test hua:** quota Lua script asli Redis par chalaya gaya. Limit tak allow hua, uske baad block, aur blocked request ne koi counter nahi badhaya. `console.js` ka `node --check` pass hai.
- Quota windows **UTC calendar** par chalti hain: day 00:00 UTC (IST 05:30) par reset hota hai, month 1 tareekh ko.
- Gateway pehle auth karta hai, phir rate limit lagata hai. Isliye galat key wali flood requests 401 paati hain par rate limit mein count nahi hoti. Baad mein IP-based "failed auth" limiter jod sakte hain.
- Analytics mein consumer ab har request log mein save hota hai. Per-consumer **charts / usage API** abhi nahi bana: agla step `route_metrics_minute` jaisa `consumer_metrics_minute`.
- **Purana bug jo mila (fix nahi kiya):** `RouteService.delete()` pehle `route_configuration_versions` mein row likhta hai, phir route delete karta hai. Par V1 mein versions table ka FK `api_routes(organization_id, routes_id)` par hai, to jis route ki versions hain uska delete FK error dega. Fix ke liye ek naye migration mein `fk_route_version_route` drop karna hoga (history route delete hone ke baad bhi bachi rahegi).
