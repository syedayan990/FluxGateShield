# FluxGateShield — Production Deployment (Release V1)

One Linux VM (Ubuntu 24.04, 4 vCPU/OCPU, 8–24 GB RAM, **amd64 or arm64**), Docker Compose, automatic HTTPS.
Everything below is copy-paste. Replace `api.example.com` with your domain.

---

## 1. Architecture (short version — useful for interviews)

```
                     Internet (only 80/443 open)
                              │
                     ┌────────▼────────┐
                     │  Caddy (TLS)    │  automatic Let's Encrypt, HTTP/3, blocks /actuator,
                     │  :80 / :443     │  replaces client X-Forwarded-For with the real client IP
                     └────────┬────────┘
                     ┌────────▼────────┐
                     │ NGINX (LB)      │  round robin, retries the other gateway on failure,
                     └───┬─────────┬───┘  re-resolves container IPs (Docker DNS)
            ┌────────────▼──┐   ┌──▼────────────┐
            │ smart-gateway │   │smart-gateway-2│  data plane: routing, rate limit, quotas, API keys/JWT,
            └──┬───┬────┬───┘   └──┬───┬────┬───┘  WAF, CORS, circuit breaker, cache, idempotency
               │   │    │          │   │    │
        Redis ◄┘   │    └──► Kafka ◄┘  │     shared counters (Redis)  ·  config + traffic events (Kafka)
                   │         │  ▲      │
     routes (REST) │         │  │ config-changed events
            ┌──────▼─────────┴──┴┐   ┌─────────────┐
            │  API-Management    │   │  Analytics  │  control plane (tenants, routes, consumers) │ traffic stats
            │  (MySQL, Flyway)   │   │  (MongoDB)  │
            └────────────────────┘   └─────────────┘
     Prometheus scrapes all Java services · Alertmanager · Grafana (internal, via SSH tunnel)
```

- **Control plane vs. data plane.** API-Management stores tenants, routes and consumers in MySQL. Gateways never touch
  MySQL: they load all active routes over REST at startup, refresh every 60 s, and reload **immediately** when
  Management publishes a "configuration changed" event on Kafka (measured: ~0.2 s from change to all gateways).
- **Stateless, horizontally scalable gateways.** Rate limits, quotas, cache and idempotency keys live in Redis, so any
  gateway can serve any request; one gateway can be stopped with no failed requests (smoke test S6).
- **Fail closed.** If Redis is unreachable, rate-limited routes answer 503 instead of letting unlimited traffic through.
- **Async analytics.** Each request emits a traffic event to Kafka; the Analytics service writes it to MongoDB, so
  analytics can never slow down or break the request path.
- **Security.** Only 80/443 are public; TLS by Caddy; databases, Redis and Kafka have no host ports at all; admin
  console/Grafana are reached through SSH tunnels; every secret is generated on the server and lives only in `.env`;
  Analytics uses a least-privilege MongoDB user (readWrite on its own database only).

---

## 2. Server preparation (once)

### 2.1 Create the VM
- Ubuntu **24.04**, at least 4 vCPU and 8 GB RAM, 50 GB disk. ARM (e.g. Oracle Ampere A1) works — all images are multi-arch.
- Cloud firewall / security list: allow **inbound TCP 22, 80, 443** and **UDP 443** (HTTP/3, optional). Nothing else.
- DNS: create an **A record** (and AAAA if you have IPv6) `api.example.com → <server public IP>`. Wait until
  `nslookup api.example.com` shows the IP — Caddy needs it to get the certificate.

### 2.2 Log in and update
```bash
ssh ubuntu@<server-ip>
sudo apt update && sudo apt -y upgrade
sudo apt -y install git openssl ufw
sudo timedatectl set-timezone UTC
```

### 2.3 Host firewall (22/80/443 only)
```bash
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow 22/tcp
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw allow 443/udp
sudo ufw enable
sudo ufw status verbose
```
> Docker publishes ports through its own iptables rules (it bypasses ufw). That is safe here because
> `compose.prod.yaml` publishes **only** 80/443 publicly; everything else is bound to `127.0.0.1` or not published.
>
> **Oracle Cloud Ubuntu images** ship extra iptables REJECT rules. If 80/443 stay unreachable, run:
> `sudo iptables -I INPUT 6 -p tcp -m multiport --dports 80,443 -j ACCEPT && sudo netfilter-persistent save`

### 2.4 Install Docker Engine + Compose plugin
```bash
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker $USER
exit            # log out and in again so the group applies
ssh ubuntu@<server-ip>
docker version && docker compose version
```

### 2.5 (8 GB machines) add swap as a safety net
```bash
sudo fallocate -l 4G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```

---

## 3. Install FluxGateShield

```bash
sudo mkdir -p /opt/fluxgateshield && sudo chown $USER: /opt/fluxgateshield
git clone <YOUR-REPO-URL> /opt/fluxgateshield
cd /opt/fluxgateshield
bash scripts/generate-prod-env.sh        # asks for DOMAIN and admin username, writes .env (mode 600)
                                         # admin username = the account seeded by the migration (default Syed-Ayan);
                                         # API-Management refuses to start if the configured account does not exist
```
- **Back up `.env`** to a password manager / safe place now. Without it the databases cannot be opened.
- The generated `.env` contains `COMPOSE_FILE=compose.prod.yaml`, so plain `docker compose …` uses the production file.

### Start
```bash
docker compose up -d --build             # first build takes 5–15 min (Maven downloads dependencies)
docker compose ps                        # wait until all services show "healthy" / "running"
```

---

## 4. Verify

```bash
docker compose ps                                          # every service Up; Java services (healthy)
curl -sI https://api.example.com/health | head -1          # HTTP/2 200  (valid Let's Encrypt certificate)
curl -s  https://api.example.com/actuator/prometheus -o /dev/null -w '%{http_code}\n'   # 404 (blocked, internal)
docker compose logs caddy | grep -i "certificate obtained"
```

**Security check — the seeded default admin password must no longer work** (run on the server; 8081 is bound to 127.0.0.1).
Replace `<OLD-DEFAULT-PASSWORD>` with the development default of the seeded account (never with your real password):
```bash
ADMIN_USER=$(grep '^FLUXGATESHIELD_ADMIN_USERNAME=' .env | cut -d= -f2)
curl -s -o /dev/null -w 'old default password -> %{http_code}\n' -H 'Content-Type: application/json' \
  -d "{\"username\":\"$ADMIN_USER\",\"password\":\"<OLD-DEFAULT-PASSWORD>\"}" http://127.0.0.1:8081/api/auth/login
#   expected: 401   (anything else: STOP - the generated password was not applied; check `docker compose logs api-management`)
docker compose logs api-management | grep -E "Password of account .* updated from the environment"   # shows both accounts on the first start
```
From your **laptop**, open an SSH tunnel to reach the internal admin UIs:
```bash
ssh -L 8081:127.0.0.1:8081 -L 8082:127.0.0.1:8082 -L 3000:127.0.0.1:3000 -L 9090:127.0.0.1:9090 ubuntu@<server-ip>
```
Then in the browser:
- Admin console: <http://localhost:8081/console> — log in with your admin user;
  password: on the server `grep '^FLUXGATESHIELD_ADMIN_PASSWORD=' /opt/fluxgateshield/.env`
- Grafana: <http://localhost:3000> (user `admin`, password `GRAFANA_ADMIN_PASSWORD` in `.env`)
- Prometheus targets: <http://localhost:9090/targets> — all **UP**

**First functional test:** in the console create an organization (activate it), a tenant admin, log in as the tenant
and create a route, e.g. path `/<org-slug>/echo/**` → `https://httpbin.org` with target prefix `/anything`, 5 req/min.
```bash
curl -i https://api.example.com/<org-slug>/echo/hello     # 200, headers X-RateLimit-Limit: 5, X-RateLimit-Remaining: 4
for i in 1 2 3 4 5; do curl -s -o /dev/null -w '%{http_code} ' https://api.example.com/<org-slug>/echo/x; done; echo
#                                                          # ... 429 once the limit is used up
```

---

## 5. Update / redeploy

```bash
cd /opt/fluxgateshield
bash scripts/backup-prod.sh              # always back up first
git pull
docker compose up -d --build             # rebuilds changed images, recreates only changed containers
docker compose ps
docker image prune -f                    # optional: remove old dangling images (not volumes)
```
- Database migrations (Flyway) run automatically when API-Management starts.
- Compose may recreate both gateways at the same time → a short interruption (≈1 min) is possible. For a
  zero-downtime gateway update, recreate them one by one:
  `docker compose up -d --no-deps smart-gateway` → wait until `docker compose ps` shows it healthy →
  `docker compose up -d --no-deps smart-gateway-2`. NGINX routes to whichever gateway is healthy.
- **Never** run `docker compose down -v` — `-v` deletes the database volumes.

**Upgrade: Analytics MongoDB user (only for servers installed before this version).** Analytics now connects with a
least-privilege user (`readWrite` on `flux_gate_shield_analytics` only) instead of the MongoDB root account. On a NEW
installation `deploy/mongo-init/01-analytics-user.js` creates it automatically on the first start. On an EXISTING
installation (the `mongo-data` volume already exists, so init scripts do not run) create it once by hand:
```bash
cd /opt/fluxgateshield
grep -q '^ANALYTICS_MONGO_USERNAME=' .env || printf 'ANALYTICS_MONGO_USERNAME=fgs_analytics\nANALYTICS_MONGO_PASSWORD=%s\n' "$(openssl rand -hex 24)" >> .env
docker compose up -d --no-deps mongo                       # passes the two variables into the mongo container
docker compose exec -T mongo sh -c 'mongosh --quiet -u "$MONGO_INITDB_ROOT_USERNAME" -p "$MONGO_INITDB_ROOT_PASSWORD" --authenticationDatabase admin /docker-entrypoint-initdb.d/01-analytics-user.js'
docker compose up -d --no-deps analytics                   # now connects as fgs_analytics
docker compose logs --tail=50 analytics | grep -iE "error|exception" || echo "analytics OK"
```

Rotate the JWT key: put the current value into `FLUXGATESHIELD_JWT_PREVIOUS_SECRETS`, set a new
`FLUXGATESHIELD_JWT_SECRET` (`openssl rand -hex 32`), `docker compose up -d`. Old tokens stay valid until they expire.

---

## 6. Backup and restore

### Backup (manual or cron)
```bash
bash scripts/backup-prod.sh                       # -> ./backups/<YYYYmmdd-HHMMSS>/ (mysql + mongo + SHA256SUMS)
crontab -e                                        # daily 02:30, keep 14 days:
30 2 * * * cd /opt/fluxgateshield && KEEP_DAYS=14 bash scripts/backup-prod.sh >> backups/backup.log 2>&1
```
Copy backups off the server regularly (e.g. `rsync -a ubuntu@<server-ip>:/opt/fluxgateshield/backups/ ./fgs-backups/`).

### Restore
```bash
cd /opt/fluxgateshield
B=backups/<YYYYmmdd-HHMMSS>
( cd $B && sha256sum -c SHA256SUMS )
docker compose stop api-management analytics smart-gateway smart-gateway-2
gunzip -c $B/mysql-Flux_Gate_Shield.sql.gz | docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot'
docker compose exec -T mongo sh -c 'mongorestore --quiet --username "$MONGO_INITDB_ROOT_USERNAME" --password "$MONGO_INITDB_ROOT_PASSWORD" --authenticationDatabase admin --archive --gzip --drop' < $B/mongo-analytics.archive.gz
docker compose start api-management analytics smart-gateway smart-gateway-2
```
The restore needs the **same `.env`** (DB user/password) as the server that made the backup.

---

## 7. Logs and troubleshooting

```bash
docker compose ps                                  # status + health
docker compose logs -f --tail=100 smart-gateway    # follow one service (Ctrl+C to stop)
docker compose logs --since 15m api-management
docker compose logs caddy | grep -iE "error|certificate"
docker stats --no-stream                           # CPU / memory per container
```
Logs rotate automatically (10 MB × 3 files per container).

| Symptom | Check |
|---|---|
| No HTTPS certificate | DNS points to the server? Ports 80+443 open in cloud firewall **and** ufw/iptables? `docker compose logs caddy` |
| 503 `POLICY_UNAVAILABLE` | Redis down or wrong password: `docker compose logs smart-gateway \| grep "root cause"` |
| 404 `ROUTE_NOT_FOUND` | Route active? Organization ACTIVE? Path starts with `/<org-slug>/`? |
| Container restarting | `docker compose logs <service>`; memory: `docker stats` (limits are in `compose.prod.yaml`) |
| API-Management refuses to start: "placeholder from .env.example" | `.env` was copied from the example instead of generated — run the generator |
| API-Management refuses to start: "FLUXGATESHIELD_ADMIN_USERNAME names account '…', which does not exist" | the admin (or gateway) username in `.env` is not the seeded account — set `FLUXGATESHIELD_ADMIN_USERNAME=Syed-Ayan` (or `FLUXGATESHIELD_GATEWAY_USERNAME=gateway-service`) and `docker compose up -d` |

---

## 8. What runs where

| Service | Image | Exposure | Memory limit |
|---|---|---|---|
| caddy | caddy:2.10-alpine | **public 80/443** | 128 MB |
| gateway-lb | nginx:1.27-alpine | internal | 64 MB |
| smart-gateway, smart-gateway-2 | built from source (eclipse-temurin:21-jre) | internal | 640 MB each |
| api-management | built from source | 127.0.0.1:8081 (SSH tunnel) | 640 MB |
| analytics | built from source | 127.0.0.1:8082 (SSH tunnel) | 640 MB |
| mysql | mysql:8.4 | internal | 768 MB |
| mongo | mongo:7.0 | internal | 768 MB |
| kafka | apache/kafka:4.4.0 (KRaft, no ZooKeeper) | internal | 768 MB |
| redis | redis:8-alpine (password, AOF) | internal | 192 MB |
| prometheus | prom/prometheus:v3.5.0 (15 d retention) | 127.0.0.1:9090 | 384 MB |
| alertmanager | prom/alertmanager:v0.28.1 | internal | 64 MB |
| grafana | grafana/grafana:12.1.0 | 127.0.0.1:3000 | 192 MB |
| **total** | all multi-arch (amd64 + arm64) | | **≈ 5.75 GB** |
