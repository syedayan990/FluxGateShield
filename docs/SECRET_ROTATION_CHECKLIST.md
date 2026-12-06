# FluxGateShield: Secret Rotation Checklist (Release V1)

**Status: PREPARED, NOT EXECUTED.** Nothing on this list was rotated automatically. No running service was touched.
This file holds **no secret values**: only variable names, where each is used, and how to rotate it.

**Rule:** any credential that was ever written outside `.env`, in source, docs, compose defaults or seed data,
counts as **compromised**. Rotate it before any public deployment. These files were cleaned, but the folder
sits under **OneDrive**, which keeps older file versions. Treat the old values as known.

---

## 1. Inventory

| # | Credential (`.env` variable) | Exposure found | Used by | Also has to change in | Priority |
|---|---|---|---|---|---|
| 1 | `FLUXGATESHIELD_DB_PASSWORD` | **Current value** was in plaintext in `IMPLEMENTATION_LOG.md` (now redacted) | API-Management (MySQL datasource, Flyway) | **MySQL server** (`ALTER USER`) | **MUST, first** |
| 2 | `FLUXGATESHIELD_ADMIN_PASSWORD` | V3-seeded default admin password was in `README.md` (now redacted); its hash is in V3 | API-Management (`AccountPasswordSync` replaces the stored hash at every start) | nothing else (DB hash is updated by the app) | **MUST**: you already set a new value; confirm with §3.2 |
| 3 | `FLUXGATESHIELD_GATEWAY_PASSWORD` | An **old** gateway password was in source/doc (removed); its hash is in V3. The current `.env` value does **not** have the old value's shape | API-Management (sync) **and** every gateway instance (login) | nothing else | SHOULD (precaution) |
| 4 | `FLUXGATESHIELD_JWT_SECRET` (+ `FLUXGATESHIELD_JWT_PREVIOUS_SECRETS`) | An older JWT secret used to be hard-coded in properties (removed earlier) | API-Management (signs), Analytics (verifies) | nothing else | **MUST** if the current value was ever the old hard-coded one; otherwise SHOULD |
| 5 | `MYSQL_HA_ROOT_PASSWORD` | Old hard-coded fallback in `compose.mysql-ha.yaml` (removed). **Missing in `.env`**: the `mysql-ha` stack now refuses to start until it is set | MySQL HA experiment only (`compose.mysql-ha.yaml`) | **both MySQL HA nodes** if their volumes already exist | MUST before using `mysql-ha` again |
| 6 | Old compose MySQL root password | Was in `IMPLEMENTATION_LOG.md` (redacted); was the default of a former Docker MySQL | nothing in the current setup (MySQL runs locally) | any MySQL that still uses it | CHECK |
| 7 | `REDIS_PASSWORD` **=** `FLUXGATESHIELD_REDIS_PASSWORD` | none found (the two currently match) | Redis server (`compose.yaml`, `compose.redis-ha.yaml`) / gateways | Redis container (`--requirepass`) | SHOULD before public deployment |
| 8 | `GRAFANA_ADMIN_PASSWORD` | none found | Grafana | **Grafana database** (see §3.8: the env var only applies on the very first start) | SHOULD |
| 9 | `GATEWAY_TLS_KEYSTORE_PASSWORD` + `certs/gateway.p12` | none found; the cert is **self-signed dev** | Gateway profile `tls` | the keystore file itself | Before production: replace with a real certificate |
| 10 | `GATEWAY_UPSTREAM_KEYSTORE_PASSWORD`, `GATEWAY_UPSTREAM_TRUSTSTORE_PASSWORD` | none found | Gateway profile `upstream-mtls` | client keystore / truststore files | only if `upstream-mtls` is used |
| 11 | `FLUXGATESHIELD_MONGODB_URI` / `FLUXGATESHIELD_MONGODB_URI_DOCKER` (if they contain a user) | none found | Analytics | MongoDB user | only if Mongo auth is enabled |
| 12 | Demo tenant user from the README walkthrough (`acme-admin`) | demo password is printed in `README.md` | API-Management login | that user in MySQL (if you created it) | change or disable it before public deployment |
| 13 | Consumer API keys | none (only hashes are stored) | Gateway | n/a | rotate only on suspicion |

---

## 2. Safe order

Run these **one at a time**, during a planned window. Verify each step before starting the next.

1. **MySQL application password (#1).** Everything else needs API-Management up.
2. **Admin password (#2).** Already set by you; only verify it.
3. **JWT secret (#4).** Zero-downtime rotation via `PREVIOUS_SECRETS`.
4. **Gateway account password (#3).** Restart Management, then each gateway.
5. **Redis (#7).** Short rate-limit/idempotency outage (fail-closed 503) while Redis restarts.
6. **Grafana (#8)**, **TLS keystore (#9/#10)**, **HA experiment MySQL (#5)**, **demo user (#12)**: independent, any order.

Before you start: back up `.env` to a safe place **outside** the project and OneDrive. Never paste values into chats, tickets or docs.

---

## 3. Procedures and verification

### 3.1 MySQL application password (`FLUXGATESHIELD_DB_PASSWORD`)
1. Generate a strong password (password manager, 24+ chars).
2. In MySQL, as an admin: `ALTER USER '<FLUXGATESHIELD_DB_USERNAME>'@'<host>' IDENTIFIED BY '<new>';`
   Do it for every host entry of that user (`SELECT user, host FROM mysql.user;`). Containers connect via `host.docker.internal`, which may be a different host entry than `localhost`.
3. Put the new value in `.env` (`FLUXGATESHIELD_DB_PASSWORD`).
4. Restart API-Management (IntelliJ, or `docker compose --profile apps up -d api-management`).
- **Verify:** `GET http://localhost:8081/health` returns UP (it runs `SELECT 1`). The startup log has no `Access denied`.
- **Better (production):** use a dedicated application user with rights only on `Flux_Gate_Shield`, not `root`.

### 3.2 Admin password (`FLUXGATESHIELD_ADMIN_PASSWORD`): verify only
- Startup is strict by default (`FLUXGATESHIELD_ACCOUNT_PASSWORDS_REQUIRED` is unset, so it defaults to `true`). Keep it unset or `true`, **never `false` outside local dev**.
- **Verify:**
  1. The API-Management log on the first start after the change shows `Password of account '<admin>' updated from the environment`. On later starts the line is absent, because the hash already matches.
  2. `POST /api/auth/login` with the new password → 200 + token.
  3. Login with the **old README/V3 default** → 401.

### 3.3 JWT secret (`FLUXGATESHIELD_JWT_SECRET`), zero downtime
1. Generate a new random secret, **at least 32 bytes** (for example `openssl rand -base64 48`).
2. In `.env`: move the current secret into `FLUXGATESHIELD_JWT_PREVIOUS_SECRETS`, then put the new one into `FLUXGATESHIELD_JWT_SECRET`.
3. Restart **Analytics first** (it then accepts both), then **API-Management** (it signs with the new one).
4. After one token lifetime (`security.jwt.expiration-seconds`, 3600 s), empty `FLUXGATESHIELD_JWT_PREVIOUS_SECRETS` and restart both again.
- **Verify:** a fresh login token works on Management (`/api/tenant/...`) **and** Analytics (`/api/analytics/...`). After step 4, a token signed with the old secret returns 401.
- **If the old value was the former hard-coded secret:** skip the `PREVIOUS_SECRETS` grace period. Every existing token must die immediately.

### 3.4 Gateway account password (`FLUXGATESHIELD_GATEWAY_PASSWORD`)
1. New value in `.env`. It must not start with `change-me` (startup check).
2. Restart **API-Management** first: it re-hashes the account at startup, before the HTTP port opens.
3. Restart **each gateway instance** (`smart-gateway`, and `smart-gateway-2` in the `ha` profile).
   Between steps 2 and 3, running gateways keep their last good route snapshot. Their refresh logs a login failure, and traffic keeps flowing.
- **Verify:** each gateway log shows `Gateway logged in to Management Service` and `Gateway configuration refreshed`. `GET :8080/health` shows a recent `lastSuccessfulRefresh`.

### 3.5 Redis (`REDIS_PASSWORD` and `FLUXGATESHIELD_REDIS_PASSWORD`, which must be **identical**)
1. Set **both** variables to the same new value.
2. Recreate Redis: `docker compose up -d redis`. **Not** `down`, which is not needed. The data volume stays.
3. Restart the gateways.
- **Expect:** while Redis restarts, routes with rate limit or idempotency answer **503** (fail-closed, by design).
- **Verify:** `docker compose exec redis redis-cli ping` returns `PONG` (auth comes from `REDISCLI_AUTH`). A rate-limited route answers 200 with `X-RateLimit-*` headers.
- With `compose.redis-ha.yaml`: the same variable also drives `--masterauth` and sentinel `auth-pass`. Recreate all of its nodes together.

### 3.6 TLS keystore (`GATEWAY_TLS_KEYSTORE_PASSWORD`, `certs/gateway.p12`)
- Dev: `bash scripts/generate-dev-certs.sh` recreates the self-signed keystore with the password from the environment. Then restart the gateway.
- **Production: use a certificate from a real CA.** Never commit `*.p12`; `.gitignore` already excludes it.
- **Verify:** `curl -vk https://localhost:8443/health` shows the new certificate (serial number / dates).

### 3.7 MySQL HA experiment (`MYSQL_HA_ROOT_PASSWORD`)
- Add `MYSQL_HA_ROOT_PASSWORD` to `.env`. The stack fails fast without it.
- If the `mysql-ha-*` volumes **already exist**, MySQL ignores the variable: it only applies on first init. Change it **inside** each running node:
  `ALTER USER 'root'@'%' IDENTIFIED BY '<new>'; ALTER USER 'root'@'localhost' IDENTIFIED BY '<new>';`
  Also update the replication user if one is configured. **Do not delete the volumes** to "reset" the password.
- **Verify:** `docker compose -f compose.mysql-ha.yaml --profile mysql-ha ps` shows both nodes healthy (the healthcheck logs in with the variable).

### 3.8 Grafana (`GRAFANA_ADMIN_PASSWORD`)
- `GF_SECURITY_ADMIN_PASSWORD` is applied **only when the `grafana-data` volume is created**. Changing `.env` later does nothing.
- Change it in the UI (Profile → Change password), or:
  `docker compose exec grafana grafana cli admin reset-admin-password '<new>'`. Then update `.env` so it stays documented.
- **Verify:** log in at `http://localhost:3000` as `admin` with the new password. The old one is rejected.

### 3.9 Demo tenant user (README `acme-admin`)
- If you created it, change its password or disable the user via the Admin console / platform API before any public deployment.

---

## 4. After rotation
- [ ] All services report healthy (`/health` on 8081, 8080, 8082; Prometheus targets UP).
- [ ] Old credentials fail: admin login, DB login, an old JWT.
- [ ] `.env` is still ignored (`git status --ignored` after `git init`).
- [ ] No new plaintext copies were made (search docs/scripts for the variable values, without printing them).
