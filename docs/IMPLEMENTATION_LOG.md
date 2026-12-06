# FluxGateShield: Implementation Log

Ye file har us kaam ka record hai jo "complete API gateway" banane ke liye kiya gaya: **kya** bana, **kyun**, **kaun si files** badli, **kaise configure** karna hai, **kaise test** karna hai, aur **kya baaki hai**.
Isi file se baad mein explanation ya presentation bana sakte ho.

> **Status:** code likha gaya hai, par **compile nahi hua aur tests nahi chale.** Is environment mein Maven Central blocked tha, isliye Java ka sirf syntax (parse) check hua.
> Jo cheezein yahan asli mein chal kar check hui:
> - quota ka Redis Lua script, asli Redis par
> - WAF ke regex, 9 attack aur 8 normal requests ke saath
> - IP range (CIDR) ka math, IPv4 aur IPv6 dono
> - `console.js` ka syntax (`node --check`)
>
> **Deploy aur test karna aapka kaam hai.** Uske steps section 6 mein hain.

---

## 0. Sabse important rule: purana behaviour nahi tootega

- Har naya feature **per route opt-in** hai. Route ke `policies` khali hain (`null`) to gateway bilkul pehle jaisa chalta hai: route → method → rate limit → idempotency → headers → backend.
- Purane API fields ke naam nahi badle (`targetBasedUrl`, `requestPerMinute` ...). Purana console ya Postman collection waise hi chalega.
- Database sirf **naye migrations** (V4, V5) se badla hai. Purani V1–V3 files ko haath nahi lagaya.
- **Jo badla hai (jaan-boojh kar):** passwords ab code mein nahi hain. Pehli baar chalane se pehle `.env` chahiye (section 1).

---

## 1. Secrets: passwords sahi jagah par

### Pehle kya galat tha

| Kahan | Kya tha |
|---|---|
| `API-Management-Service/.../application.properties` | MySQL root password (value hata di gayi; ab `.env` → `FLUXGATESHIELD_DB_PASSWORD`) aur JWT secret seedha file mein |
| `Smart-gateway-Service/.../application.properties` | gateway-service ka password hard-coded tha (value hata di gayi; ab `.env` → `FLUXGATESHIELD_GATEWAY_PASSWORD` se aata hai) |
| `Analytics-Service/.../application.properties` | JWT secret ka default value |
| `compose.yaml` | MySQL root password (value hata di gayi; ab `.env` se aata hai); Redis par koi password nahi |

### Ab

| File | Kaam |
|---|---|
| `.env.example` (**NEW**, Git mein jaata hai) | saare variables ki list, bina asli secret ke |
| `.env` (**NEW**, Git mein **nahi** jaata) | aapke asli secrets. Is zip mein random strong values ke saath pehle se banayi hui hai |
| `.gitignore` (**NEW**, root) | `.env`, `*.p12`, `*.jks` ko commit hone se rokta hai |
| teeno `application.properties` | secret sirf `${FLUXGATESHIELD_...}` se aata hai. Default nahi hai, to secret na mile to app start hi nahi hogi (fail-fast) |
| `compose.yaml` | `env_file: .env` + `${VAR}`, Redis par password; MySQL aur Mongo hataye (local install) |

Spring `.env` ko khud padh leta hai (`spring.config.import=optional:file:../.env[.properties]`). Isliye IntelliJ se chalane par bhi yahi file kaam karti hai.

### Gateway account ka password ab ek hi jagah (NEW)

- **Problem:** gateway-service ka password do jagah tha: gateway ki properties mein, aur V3 migration mein BCrypt hash. Ek jagah badlo to doosri toot jaati thi.
- **Fix:** `API-Management-Service/.../Config/AccountPasswordSync.java`. Management start hote waqt `FLUXGATESHIELD_GATEWAY_PASSWORD` ko database ke hash se compare karta hai aur alag ho to hash update kar deta hai. Gateway bhi yahi variable padhta hai.
- **Rotation:** `.env` mein naya password likho aur dono services restart karo.
- `FLUXGATESHIELD_ADMIN_PASSWORD` (REQUIRED) se platform admin ka password bhi isi tarah reset hota hai. Khaali ya "change-me..." ho to API-Management start nahi hota (local dev only: `FLUXGATESHIELD_ACCOUNT_PASSWORDS_REQUIRED=false`).

### JWT key rotation (NEW)

- **Files:** `SecurityConfig.java` (Management aur Analytics dono).
- Token hamesha naye secret (`FLUXGATESHIELD_JWT_SECRET`) se sign hota hai. Par `FLUXGATESHIELD_JWT_PREVIOUS_SECRETS` wale purane secrets bhi verify hote rehte hain.
- **Rotation steps:**
  1. Purana secret `..._PREVIOUS_SECRETS` mein daalo.
  2. Naya secret `..._SECRET` mein daalo.
  3. Restart karo.
  4. 1 ghante baad (jab purane tokens expire ho jaayein) `..._PREVIOUS_SECRETS` khali kar do.
- API keys ki rotation: ek consumer ki kai keys ho sakti hain. Nayi key banao, client ko do, phir purani **Revoke** karo. Ye feature `CONSUMER_AUTH_CHANGES.md` mein hai.

### MySQL aur MongoDB: Docker mein nahi (UPDATE)

MySQL aur MongoDB aapke PC par installed hain, isliye `compose.yaml` se dono hata diye gaye. Docker mein ab sirf **Redis + Kafka** chalte hain (aur chaho to apps, monitoring, HA).

- **MySQL:**
  - `.env` mein apna local password daalo: `FLUXGATESHIELD_DB_USERNAME` / `FLUXGATESHIELD_DB_PASSWORD`.
  - Database ek baar banao: `CREATE DATABASE IF NOT EXISTS Flux_Gate_Shield;`. Tables Flyway khud banata hai.
- **MongoDB:**
  - Bina password wale local Mongo ke liye kuch set nahi karna; default URL `mongodb://localhost:27017/...` hai.
  - Mongo par user hai to `.env` mein `FLUXGATESHIELD_MONGODB_URI` set karo.
- **Docker wale apps (profile `apps`):** inhe aapka local MySQL/Mongo `host.docker.internal` se milta hai. Ye `compose.yaml` mein pehle se set hai.
- **Local MySQL ka password:** purana password (value hata di gayi) code mein tha. Use MySQL mein badal do, aur naya sirf `.env` mein likho.

**Vault:** HashiCorp Vault nahi joda (alag server chahiye). Spring Cloud Vault ya Kubernetes Secrets mein jaana ho to sirf environment variables ka source badlega; code wahi rahega.

---

## 2. Route policies: ek JSON, saare naye features

Har route ka naya optional field `policies` hai. Database mein ye ek column `api_routes.advanced_policies` (LONGTEXT JSON) hai, jo **V5 migration** se banta hai.

- **Ek JSON kyun?** 15 features ke liye ~40 nayi columns nahi banani padin, aur naya policy jodne par migration nahi chahiye.
- **Validation (Management):** galat policy **400** deti hai aur gateway tak pahunchti hi nahi.
  - Annotations: `DTOs/Policy/RoutePolicies.java` (`@Min`, `@Pattern` ...)
  - Extra checks: `Service/RoutePolicyValidator.java` (URL, CIDR, regex, CORS `*` + credentials, canary aur blue-green saath nahi)
- **DB mapping:** `Entity/RoutePoliciesConverter.java`, aur `ApiRoutes.advancedPolicies` field.
- **Gateway:** `DTOs/RoutePolicies.java` (same shape) aur `GatewayRoute.policies`. `policiesOrEmpty()` kabhi `null` nahi deta.
- **Console:** Route form mein "Advanced policies (JSON)" textarea aur **Insert example** button. Routes table mein har active policy ka badge dikhta hai.

Poora example (har section optional hai):

```json
{
  "apiVersion": "v2",
  "cors":           { "allowedOrigins": ["http://localhost:5173"], "allowCredentials": false, "maxAgeSeconds": 600 },
  "ipFilter":       { "allow": ["10.0.0.0/8"], "deny": ["203.0.113.0/24"] },
  "waf":            { "enabled": true },
  "limits":         { "maxRequestBodyBytes": 1048576 },
  "loadBalancing":  { "strategy": "ROUND_ROBIN", "upstreams": [ { "url": "http://backend-2:9000", "weight": 1 } ] },
  "healthCheck":    { "path": "/health", "intervalSeconds": 10, "unhealthyThreshold": 2 },
  "circuitBreaker": { "enabled": true, "failureThreshold": 5, "openSeconds": 30 },
  "retry":          { "maxAttempts": 2, "backoffMs": 100, "retryOnStatus": [502, 503, 504] },
  "bulkhead":       { "maxConcurrentRequests": 50 },
  "cache":          { "ttlSeconds": 30 },
  "requestTransform":  [ { "action": "ADD_FIELD", "field": "meta.source", "value": "gateway" } ],
  "responseTransform": [ { "action": "REMOVE_FIELD", "field": "internalNotes" } ],
  "canary":         { "url": "http://backend-v2:9000", "weightPercent": 10, "headerName": "X-Canary", "headerValue": "true" },
  "blueGreen":      { "blueUrl": "http://blue:9000", "greenUrl": "http://green:9000", "active": "BLUE" },
  "streaming":      { "enabled": true }
}
```

(Note: `canary` aur `blueGreen` ek route par saath allowed nahi hain. `streaming` ke saath `cache` aur `responseTransform` allowed nahi hain. Upar sirf saare fields dikhane ke liye sab ek saath likhe hain.)

---

## 3. Gateway ka naya pipeline (`GatewayService.java`)

```
client ─► 1. route (+ API version)  ─► 1a. IP allow/deny ─► 1b. CORS preflight?
       ─► 2. method ─► 2a. API key / JWT ─► 3. route rate limit ─► 3a. plan quota
       ─► 4. body (route limit) ─► 4a. WAF ─► 4b. cache (GET)
       ─► 5. idempotency ─► 6. bulkhead ─► 7. headers + request transform
       ─► 8. backend: load balancing / canary / blue-green + circuit breaker + retry (ya streaming)
       ─► 9. response transform + header rules + idempotency/cache save
client ◄─ 10. response (+ CORS, X-Trace-Id) ;  hamesha: Prometheus metrics + Kafka traffic event
```

Har step ek alag chhoti class hai, isliye ek-ek karke samjhana aasaan hai. Nayi classes `Smart-gateway-Service/.../Gateway/Policy/` package mein hain.

---

## 4. Feature by feature

Har feature ke liye: **kaam** (kya karta hai), **file** (kahan hai), **config** (policies JSON mein kaise on karein), **response** (client ko kya milta hai).

### 4.1 Consumer authentication + 4.2 per-consumer quotas
- Pehle wale kaam se aaya hai. Poori detail `CONSUMER_AUTH_CHANGES.md` mein hai.
- **Isme naya:** `ConsumerAuthService`, `QuotaService`, `ConsumerRegistry`, V4 migration, aur console ka "Consumers & keys" page.

### 4.3 Load balancing
- **Kaam:** ek route ke kai backends.
  - `targetBaseUrl` hamesha backend no. 1 hota hai, `upstreams` extra backends hain.
  - Strategies: `ROUND_ROBIN` (1,2,3,1...), `RANDOM`, `WEIGHTED` (weight 3 wala 3 guna zyada chuna jaata hai).
- **File:** `Policy/UpstreamSelector.java`
- **Config:** `"loadBalancing": {"strategy":"WEIGHTED","upstreams":[{"url":"http://b:9000","weight":3}]}`

### 4.4 Upstream health checks
- **Kaam:**
  - **Active check:** har backend par `GET <url><path>` bhejta hai. 2xx/3xx = UP. `unhealthyThreshold` baar lagatar fail hua to DOWN, aur selector use skip karta hai.
  - Sab backends DOWN hon to bhi try karta hai, taaki galat health check ki wajah se outage na ho.
- **Files:** `Policy/UpstreamHealthChecker.java` (`@Scheduled`, async calls), `Policy/UpstreamHealthRegistry.java`
- **Dekhna:** `GET http://localhost:8080/health/upstreams` health aur circuit status dikhata hai.

### 4.5 Circuit breaker
- **Kaam:** CLOSED → (N failures lagatar) → OPEN → (`openSeconds` baad) → HALF_OPEN (sirf ek test request) → success hui to CLOSED, fail hui to wapas OPEN.
  - Failure = connection error, timeout ya 5xx.
  - Har (route, backend) ka alag breaker hota hai.
  - Saare backends OPEN hon to turant **503 CIRCUIT_OPEN** (backend ko call nahi jaati).
- **File:** `Policy/CircuitBreakerRegistry.java`. Library ki jagah ~100 lines ka khud ka code hai, taaki padhkar samjha ja sake.
- **Note:** state har gateway instance ki apni memory mein rehti hai. Resilience4j bhi aise hi karta hai.

### 4.6 Retry
- **Kaam:**
  - Connection error, timeout ya `retryOnStatus` (default 502/503/504) aane par **agle backend** par dobara try karta hai.
  - `backoffMs` ka gap rakhta hai, kul `maxAttempts` attempts tak.
  - Sirf GET/HEAD/OPTIONS/PUT/DELETE par. **POST kabhi retry nahi hota**, warna order do baar ban sakta hai.
- **File:** `Service/UpstreamCaller.java` (load balancing + circuit breaker + retry ek jagah)

### 4.7 Bulkhead
- **Kaam:** ek route par ek saath max N requests chal sakti hain. Zyada aayein to turant **503 BULKHEAD_FULL** + `Retry-After: 1`.
  - Isse ek slow backend saare Tomcat threads nahi kha sakta, aur baaki tenants safe rehte hain.
- **File:** `Policy/BulkheadService.java` (har instance mein Semaphore)

### 4.8 Canary aur blue-green
- **Canary:**
  - `weightPercent`% traffic naye version par jaata hai.
  - `headerName: headerValue` bhejne wala (jaise tester) hamesha canary par jaata hai.
  - Canary fail ho to stable version fallback ban jaata hai.
- **Blue-green:** `active: BLUE|GREEN`. Value switch karte hi 100% traffic turant doosre version par chala jaata hai, aur rollback bhi utna hi aasaan hai.
- **File:** `Policy/UpstreamSelector.java`

### 4.9 API versioning
- **Kaam:** ek hi path ke do routes ho sakte hain: ek bina `apiVersion` ke (default), ek `apiVersion: "v2"` ke saath.
  - `X-API-Version: v2` header bhejo to v2 route milta hai.
  - Header na ho ya version anjaana ho to default route milta hai.
  - Path versioning (`/acme/v1/...`, `/acme/v2/...`) pehle se hi possible thi.
- **File:** `Service/RouteRegistry.find(path, version)`

### 4.10 Per-route CORS
- **Kaam:**
  - Browser ka preflight (OPTIONS) gateway khud jawab deta hai: **204** + `Access-Control-Allow-*`. Backend ko call nahi jaati.
  - Origin allowed na ho to **403 CORS_REJECTED**.
  - Normal responses aur gateway ke error responses (jaise 401 / 429) dono par CORS headers lagte hain, taaki browser app error padh sake.
  - Backend ke apne CORS headers hata diye jaate hain, duplicate se bachne ke liye.
- **File:** `Policy/CorsPolicyService.java`

### 4.11 IP allow/deny list
- **Kaam:**
  - Client ka IP `deny` mein hai to **403 IP_BLOCKED**.
  - `allow` khali nahi hai aur IP usme nahi hai to bhi 403.
  - IPv4 aur IPv6 dono, CIDR (`10.0.0.0/8`) ke saath. Kabhi DNS lookup nahi hota.
- **File:** `Policy/IpFilterService.java`
- **Load balancer ke peeche:** `.env` mein `GATEWAY_FORWARD_HEADERS_STRATEGY=native` set karo, **sirf** tab jab LB hi ekmatra raasta ho. Warna client `X-Forwarded-For` header se apna IP fake kar sakta hai.

### 4.12 WAF (basic)
- **Kaam:** path, query aur text body (pehle 64 KB) mein attack patterns dhoondta hai. Mila to **403 WAF_BLOCKED** + log.
  - Rules: SQL injection, XSS, path traversal, command injection.
  - Double URL-encoding (`%252e%252e%252f`) bhi pakadta hai.
- **File:** `Policy/WafService.java`
- **Limitation:** ye basic layer hai, OWASP Core Rule Set jaisa full WAF nahi. Gateway ke aage Cloudflare/ModSecurity bhi laga sakte ho.

### 4.13 Body size per route
- **Kaam:** `limits.maxRequestBodyBytes` ke upar wali body ko **413** milta hai. Gateway ki global limit 10 MB hai; route usse chhoti limit rakh sakta hai.
- **File:** `GatewayService.bodyLimit()`

### 4.14 Response cache (GET)
- **Kaam:** status 200 wale GET responses Redis mein `ttlSeconds` tak rehte hain, aur saare gateway instances unhe share karte hain.
  - Response header: `X-Cache: HIT` ya `MISS`.
- **Kya cache nahi hota:** `Cache-Control: no-store/private`, `Set-Cookie`, aur 1 MB se bade responses.
- **Cache key:** org + route + **caller** + path + query + `Accept` + `X-API-Version`. Isliye consumer A ka data kabhi consumer B ko nahi milta.
- **Redis down ho to:** cache skip ho jaata hai aur request fail nahi hoti (fail-open).
- **File:** `Policy/ResponseCacheService.java`

### 4.15 Request/response body transformation
- **Kaam:** body ko beech mein badalna.
  - JSON par: `ADD_FIELD`, `REMOVE_FIELD`, `RENAME_FIELD`. Nested fields ke liye dot path: `customer.address.zip`. JSON array ho to har object par lagta hai.
  - Kisi bhi text body par: `REPLACE_TEXT` (regex).
  - Compressed (gzip) body ko nahi chhuta. Transform fail ho to body bina badle aage jaati hai.
- **File:** `Policy/BodyTransformService.java`

### 4.16 Streaming (SSE, bade downloads)
- **Kaam:** `streaming.enabled` hone par backend ka response memory mein nahi rakha jaata, chunk-by-chunk client ko jaata hai (har chunk ke baad flush). Isse SSE aur bade downloads chal jaate hain.
  - Async request timeout 1 ghanta hai.
  - Is route par idempotency storage, cache aur response transform band rehte hain.
- **Files:** `ProxyService.forwardStreaming`, `Model/StreamingProxyResponse`, `GatewayService.toClientStreaming`
- **Nahi kiya:**
  - **WebSocket** proxy: connection upgrade + do-taraf stream chahiye.
  - **gRPC**: end-to-end HTTP/2 aur trailers chahiye.

  Dono ke liye blocking Servlet gateway sahi tool nahi hai. Agar zaroorat pade to us traffic ko seedha Envoy ya nginx se bhejo, ya Spring Cloud Gateway (WebFlux) use karo.

### 4.17 TLS / HTTPS aur mTLS to backends
- **Gateway par HTTPS:**
  - Profile `tls` (`application-tls.properties`), port **8443**.
  - Dev certificate: `bash scripts/generate-dev-certs.sh` chalao, phir `.env` mein `GATEWAY_SPRING_PROFILES=tls` set karo.
- **Backends tak HTTPS + mTLS:**
  - Profile `upstream-mtls` (`application-upstream-mtls.properties`).
  - Gateway ka client certificate (keystore) aur trusted CA (truststore) Spring SSL bundle `upstream` se aate hain.
  - `Config/UpstreamHttpClientConfig.java` ek hi `HttpClient` banata hai, jo proxy aur health checks dono use karte hain.
- Normal public HTTPS backends ke liye kuch config nahi chahiye.

### 4.18 Metrics, tracing, alerts
- **Metrics:**
  - `GET /actuator/prometheus` (gateway). Metric `gateway_requests_seconds_*` ke tags hain: route, organization, outcome, status. Histogram se p95/p99 nikalta hai.
  - Files: `Policy/GatewayMetrics.java`, `pom.xml` (actuator + micrometer-registry-prometheus).
- **Tracing:**
  - W3C `traceparent` header: client ka trace id rakha jaata hai, ya naya banaya jaata hai. Backend ko naya span id jaata hai.
  - Client ko `X-Trace-Id` header milta hai, aur Analytics ke `request_logs` mein `traceId` save hota hai.
  - File: `Policy/TraceContext.java`
  - Jaeger/Tempo mein dekhne ke liye OpenTelemetry exporter baad mein jod sakte ho; header flow wahi rahega.
- **Alerts:** `monitoring/alert-rules.yml` mein ye alerts hain:
  - gateway down
  - 5xx > 5%
  - p95 > 1 s
  - circuit open
  - rate-limit/quota rejections zyada
  - WAF blocks zyada
- **Monitoring stack:** `docker compose --profile apps --profile monitoring up -d` se Prometheus `:9090`, Alertmanager `:9093` aur Grafana `:3000` chalte hain. Grafana mein Prometheus datasource pehle se connected hai.

### 4.19 High availability
- **Graceful shutdown:** teeno services mein `server.shutdown=graceful` aur 20 s timeout. Dockerfile `exec java` use karta hai, isliye JVM ko SIGTERM milta hai.
- **Compose:** har service ka healthcheck, `depends_on: service_healthy`, `restart: unless-stopped`, aur Redis/Kafka ke volumes. MySQL aur Mongo compose mein nahi hain (local install).
- **Profile `ha`:** `smart-gateway-2` + nginx load balancer, entry `http://localhost:8000`. Ek gateway band ho to traffic doosre par chala jaata hai.
  - Rate limit, quota aur cache Redis mein shared hain, isliye do instances par bhi sahi count hota hai.
  - Har instance Kafka se apna config reload karta hai.
- **Dockerfile:** non-root user, `curl` (healthcheck ke liye), memory limit `MaxRAMPercentage=75`.

### 4.20 Doosre fixes jo raaste mein hue
- **`AuditService`:** audit record kabhi save nahi hota tha. Ab save hota hai, isliye Audit log page bharega.
- **Management Kafka producer:** `max.block.ms=3000`. Kafka down ho to route save 60 s nahi atkega.
- **`logging.level.org.flywaydb`:** DEBUG se INFO kiya.

---

## 5. Har file ka hisaab

**NEW** = nayi file, **CHANGED** = purani file badli.

### API-Management-Service
| Status | File | Kyun |
|---|---|---|
| NEW | `db/migration/V4__consumers_plans_api_keys.sql` | consumers, plans, API keys, route auth columns |
| NEW | `db/migration/V5__route_advanced_policies.sql` | `advanced_policies` JSON column |
| NEW | `Entity/ConsumerPlan, ApiConsumer, ApiKey, ApiKeyStatus, RouteAuthMode, RoutePoliciesConverter` | data model |
| NEW | `Repository/ConsumerPlan..., ApiConsumer..., ApiKeyRepository` | DB access |
| NEW | `DTOs/Policy/RoutePolicies` | policies JSON + validation annotations |
| NEW | `DTOs/RequestDto/PlanRequest, ConsumerRequest, ApiKeyRequest` | request bodies |
| NEW | `DTOs/ResponseDto/PlanResponse, ConsumerResponse, ApiKeyResponse, ApiKeyCreatedResponse, GatewayConsumerResponse` | response bodies |
| NEW | `Service/ConsumerService, RoutePolicyValidator` | consumers ka logic + policies validation |
| NEW | `Controller/TenantConsumerController, GatewayConsumerController` | REST endpoints |
| NEW | `Config/AccountPasswordSync` | `.env` se password sync |
| CHANGED | `Entity/ApiRoutes` | `authMode`, `jwt*`, `advancedPolicies` |
| CHANGED | `DTOs/RequestDto/RouteRequest`, `DTOs/ResponseDto/RouteResponse` | same nayi fields |
| CHANGED | `Service/RouteService` | auth + policies ka apply/validate |
| CHANGED | `Service/AuditService` | save bug fix |
| CHANGED | `Config/SecurityConfig` | JWT key rotation |
| CHANGED | `application.properties` | secrets `.env` se, graceful shutdown, Kafka timeout |
| CHANGED | `static/console/console.js` | Consumers page, Authentication section, policies JSON editor, badges |
| CHANGED | `Dockerfile` | non-root, curl, JAVA_OPTS, exec |

### Smart-gateway-Service
| Status | File | Kyun |
|---|---|---|
| NEW | `Policy/IpFilterService, WafService, CorsPolicyService` | traffic security |
| NEW | `Policy/UpstreamSelector, UpstreamHealthChecker, UpstreamHealthRegistry, CircuitBreakerRegistry, BulkheadService` | resilience |
| NEW | `Policy/ResponseCacheService, BodyTransformService` | cache + transform |
| NEW | `Policy/TraceContext, GatewayMetrics` | observability |
| NEW | `Service/UpstreamCaller` | LB + CB + retry loop |
| NEW | `Service/ConsumerAuthService, QuotaService, ConsumerRegistry` | auth + quotas |
| NEW | `Config/UpstreamHttpClientConfig` | shared HTTP client + mTLS |
| NEW | `DTOs/RoutePolicies, GatewayConsumer` | Management se aane wala data |
| NEW | `Model/AuthenticatedConsumer, QuotaResult, StreamingProxyResponse` | models |
| NEW | `application-tls.properties, application-upstream-mtls.properties` | HTTPS profiles |
| NEW | `test/.../Policy/*Test`, `test/.../Service/ConsumerAuthServiceTest, QuotaServiceTest` | unit tests |
| CHANGED | `Service/GatewayService` | naya pipeline (section 3) |
| CHANGED | `Service/ProxyService` | chuna hua backend, streaming, shared client (purana `forward(...)` bhi hai) |
| CHANGED | `Service/RouteRegistry` | `find(path, version)`, `all()` |
| CHANGED | `Service/RateLimitingService, IdempotencyService` | per-caller key |
| CHANGED | `Service/GatewayConfigurationLoader`, `Client/ManagementApiClient` | consumers bhi load hote hain |
| CHANGED | `Service/TrafficEventPublisher`, `DTOs/TrafficEvent` | `consumerId/Name`, `traceId` |
| CHANGED | `Model/GatewayOutcome` | 10 nayi outcomes |
| CHANGED | `Model/GatewayExchange` | `consumer`, `traceId` |
| CHANGED | `DTOs/GatewayRoute` | `authMode`, `jwt*`, `policies` |
| CHANGED | `Controller/GatewayController` | `ResponseEntity<?>` (streaming ke liye) |
| CHANGED | `Controller/HealthController` | `/health/upstreams` |
| CHANGED | `Config/SecurityConfig` | `/health/**` ke liye CORS |
| CHANGED | `pom.xml` | actuator + prometheus |
| CHANGED | `application.properties` | secrets, metrics, health-check, cache, WAF, graceful shutdown |
| CHANGED | `Dockerfile` | same as Management |

### Analytics-Service
| Status | File | Kyun |
|---|---|---|
| CHANGED | `Event/TrafficEvent`, `Document/RequestLog`, `Service/TrafficIngestionService` | `consumerId`, `consumerName`, `traceId` |
| CHANGED | `Config/MongoIndexInitializer` | `consumer_time` index |
| CHANGED | `Config/SecurityConfig` | JWT key rotation |
| CHANGED | `application.properties`, `Dockerfile` | secrets `.env` se, graceful shutdown |

### Root
| Status | File | Kyun |
|---|---|---|
| CHANGED | `compose.yaml` | `.env`, MySQL aur Mongo hataye (local), healthchecks, volumes, profiles `monitoring` / `ha` |
| NEW | `.env`, `.env.example`, `.gitignore` | secrets |
| NEW | `monitoring/` | Prometheus, alert rules, Alertmanager, Grafana datasource |
| NEW | `ha/nginx.conf` | 2 gateways ke aage load balancer |
| NEW | `scripts/generate-dev-certs.sh`, `certs/README.md` | HTTPS dev certificate |
| NEW | `IMPLEMENTATION_LOG.md` (ye file), `CONSUMER_AUTH_CHANGES.md` | documentation |

---

## 6. Test kaise karna hai (aapka hissa)

1. **Build:** har service folder mein `./mvnw clean verify` chalao.
   - Compile error aaye to file + error bhejo.
   - Unit tests ko Redis ki zaroorat nahi hai. Bas `*ApplicationTests` (context load) ko infra chahiye.
2. **Start:**
   - Local MySQL aur MongoDB chalu hon, aur `.env` mein MySQL ka password ho.
   - IntelliJ se chalana ho to Docker mein sirf infra: `docker compose up -d`. Isme sirf Redis + Kafka chalte hain. Phir teeno apps IntelliJ se chalao.
   - Sab Docker mein chalana ho to: `docker compose --profile apps up -d --build`.
3. **Purana flow:** ek route bina policies ke banao. Wo pehle jaisa chalna chahiye.
4. **Har feature:** route edit karo → **Insert example** → sirf ek section rakho → save karo → `curl -i` se dekho:

| Test | Kya dekhna hai |
|---|---|
| CORS | `curl -i -X OPTIONS -H "Origin: http://localhost:5173" -H "Access-Control-Request-Method: GET" ...` → **204** + allow headers |
| IP filter | `deny: ["0.0.0.0/0"]` → **403 IP_BLOCKED** |
| WAF | `?q=%3Cscript%3E` → **403 WAF_BLOCKED** |
| Body limit | `maxRequestBodyBytes: 10`, 20 byte POST → **413** |
| Load balancing | 2 backends (`python -m http.server 9000` aur `9001`) → logs mein baari-baari |
| Circuit breaker | ek backend band karo → kuch 502, phir `/health/upstreams` par OPEN |
| Retry | GET; band backend ke baad doosra jawab deta hai |
| Bulkhead | `maxConcurrentRequests: 1` + slow backend + 2 parallel calls → ek **503 BULKHEAD_FULL** |
| Cache | 2 baar GET → `X-Cache: MISS`, phir `HIT` |
| Transform | `ADD_FIELD` → backend ko naya field milta hai |
| Canary | `X-Canary: true` header → canary backend |
| Versioning | do routes + `X-API-Version: v2` |
| Streaming | SSE backend → events turant aate hain (`curl -N`) |
| Metrics | `curl localhost:8080/actuator/prometheus \| grep gateway_requests` |
| HA | `--profile ha` → `localhost:8000`; ek gateway `docker stop` karo → traffic phir bhi chalta hai |

---

## 7. Abhi bhi baaki / limitations (honest list)

- Teeno services offline compile hoti hain aur unit tests pass hain (RELEASE_V1_READINESS.md dekho). Integration tests abhi baaki hain.
- WebSocket aur gRPC proxy nahi hai (4.16).
- WAF basic hai (4.12). Vault nahi hai (section 1).
- Circuit breaker aur bulkhead har instance mein alag-alag (in-memory) hain. Rate limit, quota aur cache Redis mein shared hain.
- **Fixed (V1):** `RouteService.delete()` FK violation - route ke version rows ab route se pehle delete hote hain (koi migration nahi). Nuksaan: deleted route ki version history nahi bachti (audit record bachta hai).
- Analytics mein per-consumer charts abhi nahi hain (data `request_logs` mein aa raha hai).
- Agar kisi organization ka slug `health` ya `actuator` hai, to `/health/**` aur `/actuator/**` gateway ke apne endpoints hain, aur us org ke routes un paths par kaam nahi karenge.
