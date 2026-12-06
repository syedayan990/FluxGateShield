-- =====================================================================
-- V5: advanced route policies as ONE JSON document per route
--     (CORS, IP filter, WAF, body limit, load balancing, health check, circuit breaker,
--      retry, bulkhead, cache, body transforms, canary, blue-green, streaming, API version)
--     NULL = no advanced policy = the route behaves exactly like before.
-- =====================================================================
ALTER TABLE api_routes
    ADD COLUMN advanced_policies LONGTEXT NULL;
