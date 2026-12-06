# Kafka HA — Step 2: Topic Replication Factor Configuration

**Status: IMPLEMENTED · STATICALLY VALIDATED (compiled + unit-tested) · NOT RUNTIME TESTED**

Builds on Step 1 ([KAFKA_HA_CONNECTIVITY.md](KAFKA_HA_CONNECTIVITY.md)). The topics the apps declare now
take their replication factor and their topic-level `min.insync.replicas` from configuration:

- **Standalone (default):** behaves exactly as before.
- **Kafka HA (opt-in override):** new topics are created with RF 3 and `min.insync.replicas=2`.

> No container was started, stopped or recreated. HA mode was not activated. No topic was created, altered,
> reassigned or deleted, and no message was produced or consumed. Kafka broker configuration is unchanged.
> All commands in this document are for later manual use only.

Not part of this step: producer `acks`, idempotence, retries, consumer retry and error handler, DLT, schemas.

---

## 1. Application-managed topics

| Topic (default name, property / env override) | Declared by (bean) | Partitions (unchanged) | Standalone RF | HA RF | HA topic `min.insync.replicas` |
|---|---|---|---|---|---|
| `gateway-configuration-events` (`gateway.kafka.configuration-topic`, env `FLUXGATESHIELD_CONFIGURATION_TOPIC`) | Management `KafkaConfig.gatewayConfigurationTopic` **and** Gateway `KafkaConfig.gatewayConfigurationTopic` | **1** | 1 | 3 | 2 |
| `gateway-traffic-events` (`gateway.kafka.traffic-topic` / `analytics.kafka.traffic-topic`, env `FLUXGATESHIELD_TRAFFIC_TOPIC`) | Gateway `KafkaConfig.gatewayTrafficTopic` **and** Analytics `KafkaConfig.gatewayTrafficTopic` | **3** | 1 | 3 | 2 |

Each topic is declared by two services. Both read the same two settings, so the definitions stay identical
no matter which service starts first. There are no other `NewTopic` beans in the project. Topic names,
partition counts, bean names, consumer groups and payloads are unchanged.

## 2. Settings and how they are selected

| Spring property (all 3 apps) | Environment variable | Default (standalone) | HA value (only in `compose.kafka-ha-apps.yaml`) |
|---|---|---|---|
| `fluxgateshield.kafka.topic.replication-factor` | `FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR` | `1` | `3` |
| `fluxgateshield.kafka.topic.min-insync-replicas` | `FLUXGATESHIELD_KAFKA_MIN_INSYNC_REPLICAS` | *empty* = not set on the topic | `2` |

- `application.properties` in each app:
  `fluxgateshield.kafka.topic.replication-factor = ${FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR:1}` and
  `fluxgateshield.kafka.topic.min-insync-replicas = ${FLUXGATESHIELD_KAFKA_MIN_INSYNC_REPLICAS:}`.
  This follows the same `${ENV:default}` pattern as the existing topic and bootstrap settings.
- **Standalone:** neither variable is set, so RF = 1 and **no** `min.insync.replicas` topic config is sent.
  The topic inherits the broker default, exactly as before. (The standalone broker in `compose.yaml` doesn't
  set `KAFKA_MIN_INSYNC_REPLICAS`, so the Kafka default of `1` applies.)
- **HA:** `compose.kafka-ha-apps.yaml` sets both variables (`"3"`, `"2"`) for `api-management`,
  `smart-gateway`, `smart-gateway-2` and `analytics`, together with the Step 1 bootstrap list, through one
  shared YAML anchor (`x-kafka-ha-env`). Activation and rollback are the same commands as in Step 1
  (KAFKA_HA_CONNECTIVITY.md §5 and §6). Switching back to standalone also removes the two variables.
- **Don't** put these variables in `.env`. Apps started from IntelliJ load `.env`, and RF 3 against the
  single standalone broker can't be satisfied: topic creation fails with `InvalidReplicationFactorException`
  and the topic would be missing. `.env` and `.env.example` were not changed.

### Minimum ISR handling

- **Startup validation** in every `KafkaConfig` constructor: RF must be ≥ 1, and a configured min ISR must
  be between 1 and RF. Otherwise the app **fails at startup** with an `IllegalStateException` that names
  both values (for example, RF 1 with min ISR 2). This stops a topic from being created that could never
  accept `acks=all` writes.
- When min ISR is set, it's added to the topic with `TopicBuilder.config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, …)`
  (`"min.insync.replicas"`). This is supported by the project's versions: **spring-kafka 4.1.2**,
  **kafka-clients 4.2.2** (Spring Boot 4.1.2), checked against the resolved jars.
- The HA brokers already have `KAFKA_MIN_INSYNC_REPLICAS: 2` as their default. Setting it on the topic as
  well makes the guarantee explicit and keeps it even if the broker default changes.
- RF 3 / min ISR 2 means writes with `acks=all` keep working while one broker is down. (This step doesn't
  change the producers' `acks`. The kafka-clients default is already `acks=all`.)

## 3. ⚠ New vs. existing topics: the reassignment limitation

Spring's `KafkaAdmin` only **creates missing** topics at app startup:

| Situation in the HA cluster | What happens when the apps start in HA mode |
|---|---|
| **1. Topic does not exist yet** | `KafkaAdmin` creates it with the declared partitions, **RF 3** and `min.insync.replicas=2`. ✅ This is the intended path. |
| **2. Topic already exists with RF 3** | Nothing is changed. Its effective min ISR is its own topic config, or the broker default (2). ✅ OK |
| **3. Topic already exists with RF 1** (for example, created by an earlier start without this step) | Nothing is changed. **RF stays 1.** `KafkaAdmin` never changes replication factor or replica assignment. If its effective min ISR is 2 (broker default), `acks=all` writes fail with `NOT_ENOUGH_REPLICAS`. ❌ This needs a separate, deliberate **partition reassignment** (§5), which is not part of this step. |
| Existing topic with more partitions than declared | Not reduced. `KafkaAdmin` only logs it. If it has fewer, `KafkaAdmin` would *add* partitions. That was already true before this step. |

Also: `KafkaAdmin.modifyTopicConfigs` is `false` by default in spring-kafka 4.1.2 (checked in the jar), and
the apps don't set `spring.kafka.admin.modify-topic-configs`. So **the apps never change the configs of an
existing topic either**, including its `min.insync.replicas`.

**Existing topic metadata:** none was recorded in earlier steps. Step 1 deliberately did not query the HA
cluster. Whether `gateway-configuration-events` / `gateway-traffic-events` already exist in the HA cluster,
and with which RF, is **unknown**. Check with V1 below **before** activating HA mode. If they exist with RF 1,
do the reassignment first, or HA writes will fail.

## 4. Manual verification commands (later, by you, read-only)

```bash
# V1  BEFORE activation: do the topics already exist in the HA cluster? RF? (decides case 1 / 2 / 3 above)
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
  --describe --topic gateway-configuration-events
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
  --describe --topic gateway-traffic-events
#     "Topic ... does not exist" = case 1;  ReplicationFactor: 3 = case 2;  ReplicationFactor: 1 = case 3

# V2  effective compose values (prints only the Kafka lines)
docker compose -f compose.yaml -f compose.kafka-ha.yaml -f compose.kafka-ha-apps.yaml \
  --profile apps --profile ha --profile kafka-ha config | grep FLUXGATESHIELD_KAFKA_

# --- after activation (KAFKA_HA_CONNECTIVITY.md §5) ---
# V3  containers got the values
for c in fluxgateshield-api-management-1 fluxgateshield-smart-gateway-1 fluxgateshield-smart-gateway-2-1 fluxgateshield-analytics-1; do
  echo "$c: RF=$(docker exec $c printenv FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR) minISR=$(docker exec $c printenv FLUXGATESHIELD_KAFKA_MIN_INSYNC_REPLICAS)"
done

# V4  topics: ReplicationFactor 3, Isr with 3 brokers per partition, partitions 1 and 3
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
  --describe --topic gateway-configuration-events
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
  --describe --topic gateway-traffic-events

# V5  topic-level min.insync.replicas=2
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-configs.sh --bootstrap-server localhost:19092 \
  --describe --entity-type topics --entity-name gateway-configuration-events
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-configs.sh --bootstrap-server localhost:19092 \
  --describe --entity-type topics --entity-name gateway-traffic-events

# V6  no startup validation error / topic creation error / NOT_ENOUGH_REPLICAS in the apps
for c in fluxgateshield-api-management-1 fluxgateshield-smart-gateway-1 fluxgateshield-analytics-1; do
  echo "== $c"; docker logs "$c" 2>&1 | grep -iE "min-insync-replicas|replication-factor|InvalidReplicationFactor|NOT_ENOUGH_REPLICAS|KafkaAdmin" | tail -10
done
```

## 5. Case 3 only: converting an existing RF=1 topic (future, separate operation, NOT done)

Kafka can't change a topic's RF directly. It's done with a **partition reassignment** that adds replicas.
This changes cluster state, so it needs its own approval, a maintenance window and a verification plan.
Outline only, **do not run as part of this step**:

1. `kafka-topics.sh --describe` to record the current leader and replicas per partition.
2. Write a reassignment JSON that keeps the current replica first in each list (so the leader doesn't move)
   and adds the other two brokers, for example `{"topic":"gateway-traffic-events","partition":0,"replicas":[1,2,3]}`.
3. `kafka-reassign-partitions.sh --bootstrap-server localhost:19092 --reassignment-json-file plan.json --execute`
   (optionally with `--throttle`), then `--verify` until it's complete.
4. If needed, set the topic config explicitly:
   `kafka-configs.sh --alter --entity-type topics --entity-name <topic> --add-config min.insync.replicas=2`.
5. Confirm with V4 and V5.

Never delete and recreate the topic as a shortcut: that loses its data and the consumer offsets become meaningless.

## 6. Files

| File | Change |
|---|---|
| `API-Management-Service/src/main/java/in/FluxGateShield/Management/Config/KafkaConfig.java` | `replicas(1)` → configured RF, optional `min.insync.replicas`, startup validation |
| `Smart-gateway-Service/src/main/java/in/FluxGateShield/Gateway/Config/KafkaConfig.java` | same, for both topics |
| `Analytics-Service/src/main/java/in/FluxGateShield/Analytics/Config/KafkaConfig.java` | same. `kafkaErrorHandler` is unchanged |
| `*/src/main/resources/application.properties` (3 files) | +2 properties after `spring.kafka.bootstrap-servers` |
| `compose.kafka-ha-apps.yaml` | env moved into the `x-kafka-ha-env` anchor, + `FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR: "3"`, `FLUXGATESHIELD_KAFKA_MIN_INSYNC_REPLICAS: "2"`. Bootstrap list and `depends_on` are unchanged |
| `KAFKA_HA_CONNECTIVITY.md` | §4 / §8 cross-reference to this step |
| **NEW** `KAFKA_TOPIC_REPLICATION.md` | this document |
| **NEW** `*/src/test/java/.../Config/KafkaConfigTest.java` (3 files) | property binding and validation unit tests (no Kafka, no `.env`) |

Not modified: `compose.yaml`, `compose.kafka-ha.yaml`, `.env`, `.env.example`, all other Java classes.

Pre-change snapshot (copies + SHA-256), kept outside the project:
`<local-backup-folder>/kafka-ha-step2-topic-replication-snapshots/20261206-050457/`
(The Step 1 snapshot `kafka-ha-step1-connectivity-snapshots/20261206-045813/` is untouched.)

## 7. Validation performed

| Check | Result |
|---|---|
| `mvnw -o test -Dtest=KafkaConfigTest` in each of the 3 services (compiles main + test) | 4/4 passed in each service (12 total) |
| Tests cover | standalone defaults (RF 1, no topic config, names and partitions unchanged); HA env (RF 3, `min.insync.replicas=2`); min ISR > RF fails startup; RF 0 / min ISR 0 fail startup. Values come from the real `application.properties` lines |
| Existing unit tests (`!*ApplicationTests`), Gateway and Analytics | all passed (Gateway 34, Analytics 5 excluding the new ones) |
| `*ApplicationTests` (full context) | **not run**: they would connect to MySQL / Mongo / Redis / Kafka |
| `docker compose … config --quiet`, standalone and HA | OK |
| Resolved env, standalone | only `FLUXGATESHIELD_KAFKA_SERVERS=kafka:29092`. The new variables are absent, so the defaults apply |
| Resolved env, HA | all 4 app services: servers = HA list, RF `"3"`, min ISR `"2"`. Broker services: no app variables |
