-- =====================================================================
-- V4: Consumer authentication + per-consumer quotas (plans)
--
--   consumer_plans  : a tenant's pricing/usage tiers, e.g. FREE = 60/min, 1 000/day
--   api_consumers   : who calls the tenant's APIs (a mobile app, a partner, ...)
--                     every consumer is on exactly one plan
--   api_keys        : secret keys of a consumer. Only the SHA-256 hash is stored,
--                     the raw key is shown ONE time when it is created
--   api_routes      : new columns that say how a route authenticates callers
--                     NONE | API_KEY | JWT | API_KEY_OR_JWT
-- =====================================================================

CREATE TABLE consumer_plans
(
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    organization_id     BIGINT       NOT NULL,
    name                VARCHAR(100) NOT NULL,
    description         VARCHAR(500) NULL,
    requests_per_minute INTEGER      NULL,   -- NULL = no limit for this window
    requests_per_day    INTEGER      NULL,
    requests_per_month  INTEGER      NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    CONSTRAINT pk_consumer_plans PRIMARY KEY (id),
    CONSTRAINT uk_consumer_plans_org_name UNIQUE (organization_id, name),
    CONSTRAINT fk_consumer_plans_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id)
) ENGINE = InnoDB;

CREATE TABLE api_consumers
(
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    organization_id BIGINT       NOT NULL,
    plan_id         BIGINT       NOT NULL,
    name            VARCHAR(100) NOT NULL,
    description     VARCHAR(500) NULL,
    jwt_client_id   VARCHAR(200) NULL,       -- OAuth client id (value of the route's jwtClientClaim)
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    CONSTRAINT pk_api_consumers PRIMARY KEY (id),
    CONSTRAINT uk_api_consumers_org_name UNIQUE (organization_id, name),
    CONSTRAINT uk_api_consumers_org_jwt_client UNIQUE (organization_id, jwt_client_id),
    CONSTRAINT fk_api_consumers_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT fk_api_consumers_plan
        FOREIGN KEY (plan_id) REFERENCES consumer_plans (id)
) ENGINE = InnoDB;

CREATE TABLE api_keys
(
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    consumer_id BIGINT       NOT NULL,
    label       VARCHAR(100) NULL,
    key_prefix  VARCHAR(16)  NOT NULL,       -- first characters, only to recognise a key in the UI
    key_hash    VARCHAR(64)  NOT NULL,       -- SHA-256 hex of the full key
    status      VARCHAR(20)  NOT NULL,       -- ACTIVE | REVOKED
    expires_at  DATETIME(6)  NULL,
    created_at  DATETIME(6)  NOT NULL,
    revoked_at  DATETIME(6)  NULL,
    CONSTRAINT pk_api_keys PRIMARY KEY (id),
    CONSTRAINT uk_api_keys_hash UNIQUE (key_hash),
    CONSTRAINT fk_api_keys_consumer
        FOREIGN KEY (consumer_id) REFERENCES api_consumers (id) ON DELETE CASCADE
) ENGINE = InnoDB;

ALTER TABLE api_routes
    ADD COLUMN auth_mode        VARCHAR(20)   NOT NULL DEFAULT 'NONE',
    ADD COLUMN jwt_issuer       VARCHAR(500)  NULL,
    ADD COLUMN jwt_jwks_uri     VARCHAR(1000) NULL,
    ADD COLUMN jwt_audience     VARCHAR(200)  NULL,
    ADD COLUMN jwt_client_claim VARCHAR(100)  NULL;
