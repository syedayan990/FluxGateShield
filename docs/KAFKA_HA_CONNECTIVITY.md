# Kafka HA — Step 1: Application Connectivity

**Status: IMPLEMENTED · STATICALLY VALIDATED · NOT RUNTIME TESTED**

This step only lets the three Spring Boot apps connect to the existing 3-broker Kafka HA cluster
(`compose.kafka-ha.yaml`) as an **opt-in**. The standalone broker stays the default.
Topics, replication factor, `min.insync.replicas`, acks, idempotence, retries, DLTs and error handlers
are **not** touched here. Those come in later steps.

> **No runtime testing has been performed.** No container was started, stopped, recreated or restarted.
> No Kafka topic was created or changed, and no message was sent. All commands below are documentation only.

---

## 1. Existing standalone connection (unchanged, still the default)

All three apps read one variable:

| Service | Property (application.properties) | Default (IntelliJ / host) | Value in `compose.yaml` (containers) |
|---|---|---|---|
| API-Management-Service | `spring.kafka.bootstrap-servers = ${FLUXGATESHIELD_KAFKA_SERVERS:localhost:9092}` | `localhost:9092` | `kafka:29092` |
| Smart-gateway-Service (`smart-gateway`, `smart-gateway-2`) | `spring.kafka.bootstrap-servers=${FLUXGATESHIELD_KAFKA_SERVERS:localhost:9092}` | `localhost:9092` | `kafka:29092` |
| Analytics-Service | `spring.kafka.bootstrap-servers = ${FLUXGATESHIELD_KAFKA_SERVERS:localhost:9092}` | `localhost:9092` | `kafka:29092` |

Every Kafka producer, consumer and admin client in the three apps comes from Spring Boot auto-configuration,
so all of them use `spring.kafka.bootstrap-servers`. There is no custom `ProducerFactory`, `ConsumerFactory`,
`KafkaAdmin` or hard-coded bootstrap address anywhere in the Java code. Because of that, **no Java or
`.properties` change was needed**. Switching the environment variable switches every client.

The standalone broker `kafka` (compose.yaml) has the listener `DOCKER://kafka:29092` for containers and
`PLAINTEXT://localhost:9092` for the host.

## 2. New HA bootstrap configuration

New optional override file: **`compose.kafka-ha-apps.yaml`**. It only:

- sets `FLUXGATESHIELD_KAFKA_SERVERS=kafka-ha-1:19092,kafka-ha-2:19092,kafka-ha-3:19092` for
  `api-management`, `smart-gateway`, `smart-gateway-2` and `analytics` (same list for all of them), and
- adds `depends_on: kafka-ha-1/2/3 (service_healthy)` to those services. This is additive: the existing
  dependency on `kafka` stays.

The compose `environment:` value overrides anything from `env_file: .env`, so `.env` is neither needed nor changed.

### Exact internal broker addresses (from `compose.kafka-ha.yaml`)

| Broker service | Node ID | Internal listener (used by the apps) | Advertised internal address | Host-published (NOT used by containers) |
|---|---|---|---|---|
| `kafka-ha-1` | 1 | `INTERNAL://:19092` | `kafka-ha-1:19092` | `localhost:29092` → container 9092 |
| `kafka-ha-2` | 2 | `INTERNAL://:19092` | `kafka-ha-2:19092` | `localhost:39092` → container 9092 |
| `kafka-ha-3` | 3 | `INTERNAL://:19092` | `kafka-ha-3:19092` | `localhost:49092` → container 9092 |

The apps reach the brokers on the `INTERNAL` listener, so the brokers return their `INTERNAL` advertised
addresses (`kafka-ha-N:19092`), which resolve inside the Docker network. No `localhost` address and no
host port is used inside containers.

## 3. Docker network assumptions

- `compose.yaml` and `compose.kafka-ha.yaml` declare **no custom networks**. All their services join the
  project default network.
- Both files are in the same directory, so the project name is `fluxgateshield` and the shared network is
  **`fluxgateshield_default`**. `.env` sets no `COMPOSE_PROJECT_NAME`.
- A read-only `docker ps` (at implementation time) showed `kafka-ha-1/2/3`, `api-management`,
  `smart-gateway`, `smart-gateway-2` and `analytics` all on `fluxgateshield_default`. **No network change
  is required.**
- If you ever start a stack with a different project name (`-p` or `COMPOSE_PROJECT_NAME`), the apps and the
  brokers end up on different networks and the hostnames won't resolve. Always use the default project name.
- The separate `mysql-ha-net` / `mongo-ha-net` networks are unrelated and were not touched.

## 4. ⚠ Known limitation: blocker for HA activation (RF=1 topic declarations)

> **Update (Step 2, see [KAFKA_TOPIC_REPLICATION.md](KAFKA_TOPIC_REPLICATION.md)):** the declarations below
> are now configurable. With `compose.kafka-ha-apps.yaml`, **newly created** topics get RF 3 and
> `min.insync.replicas=2`, and standalone stays RF 1. Topics that **already exist** in the HA cluster with
> RF 1 are still not changed by the apps. They need a separate partition reassignment (KAFKA_TOPIC_REPLICATION.md
> §3 and §5). The text below describes the state at the end of Step 1.

Unchanged in Step 1, by design. These `NewTopic` beans exist:

| Declared in | Topic (default name) | Partitions | Replicas |
|---|---|---|---|
| Management `Config/KafkaConfig.java` | `gateway-configuration-events` | 1 | **1** |
| Gateway `Config/KafkaConfig.java` | `gateway-configuration-events` | 1 | **1** |
| Gateway `Config/KafkaConfig.java` | `gateway-traffic-events` | 3 | **1** |
| Analytics `Config/KafkaConfig.java` | `gateway-traffic-events` | 3 | **1** |

The HA brokers run with `KAFKA_MIN_INSYNC_REPLICAS: 2` and `KAFKA_DEFAULT_REPLICATION_FACTOR: 3`.

- **If these topics do NOT already exist in the HA cluster**, Spring's `KafkaAdmin` creates them at app
  startup with **replication factor 1**. Such a topic inherits `min.insync.replicas=2`, which is more than its
  single replica. The Kafka client default producer setting is `acks=all` (the apps don't override it), so
  **every produce to these topics fails with `NOT_ENOUGH_REPLICAS`**:
  - Management: route-change events are not delivered. The gateway's 60 s scheduled refresh still catches up.
  - Gateway: traffic events are dropped (fire-and-forget, 5 s delivery timeout), so Analytics gets no data.
  - The topic would also have no fault tolerance (single replica).
- **If the topics already exist with RF=3** (for example, created manually earlier), `KafkaAdmin` leaves the
  replication factor alone and the apps should work. If an existing topic has more partitions than declared
  (HA default `num.partitions=3` vs. the declared 1), `KafkaAdmin` cannot reduce it and only logs a message.

**Before activating HA mode with real traffic:** do the upcoming "topic replication factor" step, or confirm
that both topics already exist in the HA cluster with RF=3 (see test command T3 below). This step does not fix this.

Other behaviour to expect when switching:

- Consumer groups (`smart-gateway-configuration`, `analytics-service`, …) have no committed offsets in the
  HA cluster yet. With `auto-offset-reset=earliest`, they read the HA topics from the beginning. Gateway
  reloads are idempotent, and Analytics de-duplicates by event id.
- Standalone and HA are **separate clusters**. Events produced while in HA mode stay in the HA cluster and
  are not visible after switching back, and the reverse is also true.

## 5. Activate HA mode manually (documentation only, not executed)

Prerequisite: the three HA brokers are running and healthy (they are already part of project `fluxgateshield`).

```bash
# 0) confirm the brokers are healthy (read-only)
docker compose -f compose.yaml -f compose.kafka-ha.yaml --profile kafka-ha ps kafka-ha-1 kafka-ha-2 kafka-ha-3

# 1) recreate ONLY the app containers with the HA bootstrap list
#    --no-deps : don't touch kafka / kafka-ha-* / redis / api-management dependencies
#    --no-build: reuse the existing images
docker compose -f compose.yaml -f compose.kafka-ha.yaml -f compose.kafka-ha-apps.yaml \
  --profile apps --profile ha --profile kafka-ha \
  up -d --no-deps --no-build api-management smart-gateway smart-gateway-2 analytics
```

(Leave out `--profile ha` and `smart-gateway-2` if you don't run the second gateway.)

Notes:

- Compose may warn about **orphan containers** (redis-ha, mongo-ha, mysql-ha, …) because their compose files
  aren't in this command. That warning is harmless. **Never add `--remove-orphans`**: it would delete those
  containers.
- The override **must** be combined with `compose.kafka-ha.yaml` and `--profile kafka-ha`. Otherwise Compose
  rejects the config (`depends on undefined service "kafka-ha-…"`), and nothing starts.
- The standalone `kafka` service is not modified or stopped. It just isn't used by the apps in HA mode.
- Apps run from IntelliJ (host) are **not** covered by this override. If you ever want that, the host-side
  addresses would be the EXTERNAL listeners `localhost:29092,localhost:39092,localhost:49092`, set via
  `FLUXGATESHIELD_KAFKA_SERVERS` in the run configuration. Not validated in this step.

## 6. Switch back to standalone mode (documentation only)

Recreate the apps from `compose.yaml` alone. This brings back `FLUXGATESHIELD_KAFKA_SERVERS=kafka:29092`:

```bash
docker compose -f compose.yaml --profile apps --profile ha \
  up -d --no-deps --no-build api-management smart-gateway smart-gateway-2 analytics
```

Again: ignore orphan warnings and **never use `--remove-orphans`**. To disable HA permanently, just stop
passing `-f compose.kafka-ha-apps.yaml`. Deleting the file is optional.

## 7. Manual connectivity tests (to run later, by you)

```bash
# T1  effective config the apps would get (prints only the Kafka line, no secrets)
docker compose -f compose.yaml -f compose.kafka-ha.yaml -f compose.kafka-ha-apps.yaml \
  --profile apps --profile ha --profile kafka-ha config | grep KAFKA_SERVERS

# T2  TCP reachability of every broker from inside an app container (before or after activation)
for c in fluxgateshield-api-management-1 fluxgateshield-smart-gateway-1 fluxgateshield-smart-gateway-2-1 fluxgateshield-analytics-1; do
  for b in kafka-ha-1 kafka-ha-2 kafka-ha-3; do
    docker exec "$c" curl -s -o /dev/null --max-time 3 "telnet://$b:19092" </dev/null; echo "$c -> $b:19092 exit=$?"
  done
done
#     exit=0 or 28 (timeout after connecting) = port reachable; 6 = name not resolved; 7 = connection refused

# T3  (read-only) do the topics exist in the HA cluster, and with what RF?  -> section 4 blocker
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
  --describe --topic gateway-configuration-events
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
  --describe --topic gateway-traffic-events

# --- after activation (section 5) ---
# T4  the containers really got the HA list
for c in fluxgateshield-api-management-1 fluxgateshield-smart-gateway-1 fluxgateshield-smart-gateway-2-1 fluxgateshield-analytics-1; do
  echo -n "$c: "; docker exec "$c" printenv FLUXGATESHIELD_KAFKA_SERVERS
done

# T5  Kafka client startup logs (bootstrap.servers line, NOT_ENOUGH_REPLICAS / connection errors)
docker logs fluxgateshield-api-management-1 2>&1 | grep -iE "bootstrap.servers|NOT_ENOUGH_REPLICAS|disconnected|kafka" | tail -20
docker logs fluxgateshield-analytics-1     2>&1 | grep -iE "bootstrap.servers|partitions assigned|kafka" | tail -20

# T6  consumer groups registered in the HA cluster (read-only)
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:19092 --list
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:19092 \
  --describe --group analytics-service
```

## 8. Files changed

| File | Change |
|---|---|
| `compose.kafka-ha-apps.yaml` | **NEW**: optional override with the HA bootstrap list for the 4 app services |
| `KAFKA_HA_CONNECTIVITY.md` | **NEW**: this document |

**Not modified:** `compose.yaml`, `compose.kafka-ha.yaml`, `.env`, `.env.example`, all
`application.properties`, all `KafkaConfig.java` and every other Java file.

Step 2 (topic replication) later modified `compose.kafka-ha-apps.yaml`, this file, the 3 `KafkaConfig.java`
and the 3 `application.properties`. See [KAFKA_TOPIC_REPLICATION.md](KAFKA_TOPIC_REPLICATION.md) §6.

Pre-change baseline (copies + SHA-256 of the Kafka-relevant files; `.env` intentionally excluded), kept outside the project:
`<local-backup-folder>/kafka-ha-step1-connectivity-snapshots/20261206-045813/`

## 9. Static validation performed

| Check | Result |
|---|---|
| `docker compose -f compose.yaml --profile apps --profile ha config --quiet` | OK |
| `… -f compose.kafka-ha.yaml -f compose.kafka-ha-apps.yaml --profile apps --profile ha --profile kafka-ha config --quiet` | OK |
| same without `--profile ha` | OK |
| same without `--profile kafka-ha` | rejected as expected (`depends on undefined service "kafka-ha-3"`) |
| Resolved `FLUXGATESHIELD_KAFKA_SERVERS`, standalone | `kafka:29092` for all 4 app services |
| Resolved `FLUXGATESHIELD_KAFKA_SERVERS`, HA | `kafka-ha-1:19092,kafka-ha-2:19092,kafka-ha-3:19092` for all 4 app services |
| SHA-256 of `compose.yaml`, `compose.kafka-ha.yaml`, `.env.example` after the change | identical to baseline |
