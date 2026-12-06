# Kafka HA — Step 6: Producer Reliability

**Status: IMPLEMENTED · BUILD-VERIFIED · NOT RUNTIME-TESTED**

Previous steps: [KAFKA_HA_CONNECTIVITY.md](KAFKA_HA_CONNECTIVITY.md) (Step 1) and
[KAFKA_TOPIC_REPLICATION.md](KAFKA_TOPIC_REPLICATION.md) (Step 2). After those, the HA topics were created
(RF 3, `min.insync.replicas=2`) and app-to-broker TCP was verified 12/12.

> No message was produced or consumed. No container or broker was started, stopped or restarted, and HA mode
> was not activated. The tests never create a Kafka producer and never connect to any broker.

Not part of this step: consumer retry, DLT, consumer error handlers, schemas, topics, broker changes.

---

## 1. Which services actually produce

| Service | Producer? | Class | Topic | Key | Send style |
|---|---|---|---|---|---|
| API-Management-Service | **yes** | `Event/GatewayConfigurationKafkaPublisher` (`@TransactionalEventListener(AFTER_COMMIT)`) | `gateway-configuration-events` | `<orgId>:<routeId or "organization">` | async, failure is logged (`whenComplete`) |
| Smart-gateway-Service (`smart-gateway`, `smart-gateway-2`) | **yes** | `Service/TrafficEventPublisher` | `gateway-traffic-events` | organization id (or `"unmatched"`) | fire-and-forget, failure is logged as a warning |
| Analytics-Service | **no**, consumer only | — (no `KafkaTemplate`, no `send()`. `DefaultErrorHandler` has no recoverer) | — | — | — |

Inspection found **no** custom `ProducerFactory`, `DefaultKafkaProducerFactory`, `new KafkaProducer`,
`RoutingKafkaTemplate`, `ReplyingKafkaTemplate`, `ProducerConfig` usage or Kafka transactions in any service.
Both producers inject the **single Spring Boot auto-configured `KafkaTemplate`**, which is backed by one
`DefaultKafkaProducerFactory` per service and configured from `spring.kafka.producer.*`. So there is exactly
one producer configuration per producing service.

Versions (from the resolved jars): Spring Boot **4.1.2**, spring-kafka **4.1.2**, kafka-clients **4.2.2**.

## 2. Existing producer settings (unchanged by this step)

| Setting | Management | Gateway |
|---|---|---|
| key / value serializer | `StringSerializer` | `StringSerializer` |
| `max.block.ms` | 3000 | 1000 |
| `delivery.timeout.ms` | client default 120000 | **5000** (existing, deliberate fire-and-forget) |
| `request.timeout.ms` | client default 30000 | **3000** |
| `acks`, `enable.idempotence`, `retries`, `max.in.flight.requests.per.connection` | not set | not set |

**Effective kafka-clients 4.2.2 defaults** (read from the library's own `ProducerConfig`, not assumed):
`acks=all` (-1), `enable.idempotence=true`, `retries=2147483647`, `max.in.flight.requests.per.connection=5`,
`linger.ms=5`, `transactional.id=null`.

So both producers **were already effectively idempotent with `acks=all`**, but only *implicitly*. With an
implicit default, a later conflicting setting (for example `acks=1`, `retries=0` or `max.in.flight=6`) makes
kafka-clients **silently turn idempotence off**.

## 3. What this step changes: HA-only explicit pinning

Only `compose.kafka-ha-apps.yaml` changed. A new anchor `x-kafka-ha-producer-env` (= the Step 1/2
`x-kafka-ha-env` + two variables) is applied to **`api-management`, `smart-gateway` and `smart-gateway-2`
only**. `analytics` keeps `x-kafka-ha-env`.

| Environment variable (HA only) | Bound by Spring Boot to | Value |
|---|---|---|
| `SPRING_KAFKA_PRODUCER_ACKS` | `spring.kafka.producer.acks` | `all` |
| `SPRING_KAFKA_PRODUCER_PROPERTIES_ENABLE_IDEMPOTENCE` | `spring.kafka.producer.properties[enable.idempotence]` | `true` |

This is standard Spring Boot environment-variable binding, and the unit tests verify it with a real
system-environment property source (§6). When `enable.idempotence=true` is **explicit**, kafka-clients
**refuses to create the producer** (`ConfigException`) if any setting conflicts with it. So in HA mode,
reliability can't be lost silently.

### Effective HA producer configuration

| Setting | Management (HA) | Gateway (HA) | Source |
|---|---|---|---|
| `acks` | **all** | **all** | explicit (HA env) |
| `enable.idempotence` | **true** | **true** | explicit (HA env) |
| `retries` | 2147483647 (> 0 ✔) | 2147483647 (> 0 ✔) | client default, bounded in time by `delivery.timeout.ms` |
| `max.in.flight.requests.per.connection` | 5 (≤ 5 ✔, ordering kept with idempotence) | 5 (≤ 5 ✔) | client default |
| `delivery.timeout.ms` | 120000 | 5000 | unchanged |
| `transactional.id` | none | none | no transactions |

With the HA topics at RF 3 / `min.insync.replicas=2`, a write is acknowledged only once at least 2 of the 3
brokers have it. One broker can be down without losing acknowledged writes and without blocking producers.

### How standalone mode is preserved

Without `-f compose.kafka-ha-apps.yaml`, none of these variables exist. The tests and `docker compose config`
both confirm the producer configuration is **identical to before**: no `acks` / `idempotence` keys, same
timeouts, same serializers. No Java class, `application.properties`, `.env` or `.env.example` was changed.
(`.env` contains no `SPRING_KAFKA_*` keys, checked by key name only.)

### Why no transactions

Management publishes **after** the MySQL transaction commits. There is no Kafka-to-Kafka read-process-write
flow and no multi-topic atomic write, so Kafka transactions would add nothing here. They wouldn't make the
DB commit and the Kafka send atomic either; that would need a transactional outbox, which is a separate
design decision. The gateway's events are independent per-request facts. Not implemented.

## 4. Idempotence limits and duplicates

- Idempotence removes duplicates caused by the **producer's own internal retries** (network glitch, leader
  failover) **within one producer session and per partition**. It also keeps per-partition order with up to 5
  requests in flight.
- It does **not** remove duplicates caused by:
  - the application calling `send()` twice for the same event,
  - an app restart (new producer id) between a send and its acknowledgement,
  - consumers re-reading after a rebalance or offset reset.
- Consumers are already tolerant of duplicates:
  - Analytics uses the event id as the Mongo `_id`, so a redelivery is ignored.
  - A gateway configuration event only triggers a reload, which is idempotent.
- **Gateway, `delivery.timeout.ms=5000` (existing, unchanged on purpose):** retries continue for at most 5 s. If
  a leader election or an ISR shortfall (fewer than 2 brokers in sync) lasts longer, the traffic event fails.
  It's logged with `Traffic event … was not delivered` and **dropped**. This is the existing
  "analytics never slows traffic" design. Changing it is a product decision, not part of this step.
- **Management:** retries continue for up to 120 s. If delivery still fails (for example, 2 brokers are down,
  `NOT_ENOUGH_REPLICAS`), the event is logged as `NOT delivered`, and the gateway's existing 60 s scheduled
  refresh catches up.
- `acks=all` with `min.insync.replicas=2` means: **with only one broker left in sync, writes are rejected**
  (no silent data loss), and the behaviour above applies.

## 5. Manual verification commands (later, by you)

Run these after activating HA mode (KAFKA_HA_CONNECTIVITY.md §5). In Git Bash, prefix the `docker exec`
commands that contain `/opt/kafka/...` with `MSYS_NO_PATHCONV=1`.

```bash
# M1  effective compose values (prints only Kafka-related lines)
docker compose -f compose.yaml -f compose.kafka-ha.yaml -f compose.kafka-ha-apps.yaml \
  --profile apps --profile ha --profile kafka-ha config | grep -E "FLUXGATESHIELD_KAFKA_|SPRING_KAFKA_"

# M2  the variables inside the running producer containers
for c in fluxgateshield-api-management-1 fluxgateshield-smart-gateway-1 fluxgateshield-smart-gateway-2-1; do
  echo "$c: acks=$(docker exec $c printenv SPRING_KAFKA_PRODUCER_ACKS) idempotence=$(docker exec $c printenv SPRING_KAFKA_PRODUCER_PROPERTIES_ENABLE_IDEMPOTENCE)"
done

# M3  kafka-clients logs the effective ProducerConfig when the first producer is created
#     (Management: on the first route change. Gateway: on the first proxied request)
docker logs fluxgateshield-api-management-1 2>&1 | grep -E "^\s*(acks|enable.idempotence|retries|max.in.flight.requests.per.connection|delivery.timeout.ms|bootstrap.servers) = " | tail -6
docker logs fluxgateshield-smart-gateway-1  2>&1 | grep -E "^\s*(acks|enable.idempotence|retries|max.in.flight.requests.per.connection|delivery.timeout.ms|bootstrap.servers) = " | tail -6
#     expected: acks = -1, enable.idempotence = true, retries = 2147483647, max.in.flight... = 5

# M4  the idempotent producer got a producer id (log line from kafka-clients)
docker logs fluxgateshield-smart-gateway-1 2>&1 | grep -i "ProducerId set to" | tail -3

# M5  no delivery failures
docker logs fluxgateshield-api-management-1 2>&1 | grep -E "NOT delivered|NOT_ENOUGH_REPLICAS" | tail
docker logs fluxgateshield-smart-gateway-1  2>&1 | grep -E "was not delivered|NOT_ENOUGH_REPLICAS" | tail
```

## 6. Build and test results

| Check | Result |
|---|---|
| `KafkaProducerReliabilityTest` (Management): standalone unchanged + effective `acks=all`/idempotence by default; HA env pins `acks=all` + `enable.idempotence=true` on the `KafkaTemplate`'s `DefaultKafkaProducerFactory`; HA + `retries=0` is rejected with `ConfigException` | **3/3 passed** |
| `KafkaProducerReliabilityTest` (Gateway): same 3 cases + existing timeouts unchanged + `delivery.timeout.ms ≥ linger.ms + request.timeout.ms` | **3/3 passed** |
| How the tests work | Real `KafkaAutoConfiguration`, the real `spring.kafka.producer.*` lines from `application.properties`, HA variables injected as a real system-environment property source. The effective config is validated by kafka-clients' own `ProducerConfig`. Bootstrap is `unit-test-no-connect.invalid:9092`, `spring.kafka.admin.auto-create=false`, and no producer is created |
| Step 2 `KafkaConfigTest` (Management, Gateway) | 4/4 + 4/4 passed |
| Gateway full unit suite (`!*ApplicationTests`) | 41/41 passed |
| `*ApplicationTests` | not run (would connect to real MySQL / Redis / Kafka) |
| `docker compose config --quiet`, standalone and HA | OK |
| Resolved env, standalone | only `FLUXGATESHIELD_KAFKA_SERVERS=kafka:29092` (unchanged) |
| Resolved env, HA | Management + both gateways: HA bootstrap, RF 3, min ISR 2, `SPRING_KAFKA_PRODUCER_ACKS=all`, `SPRING_KAFKA_PRODUCER_PROPERTIES_ENABLE_IDEMPOTENCE=true`. Analytics: no producer variables |

## 7. Files

| File | Change |
|---|---|
| `compose.kafka-ha-apps.yaml` | **modified**: `x-kafka-ha-producer-env` anchor, used by the 3 producer services. Header comment updated |
| `KAFKA_PRODUCER_RELIABILITY.md` | **new**: this document |
| `API-Management-Service/src/test/java/in/FluxGateShield/Management/Config/KafkaProducerReliabilityTest.java` | **new** |
| `Smart-gateway-Service/src/test/java/in/FluxGateShield/Gateway/Config/KafkaProducerReliabilityTest.java` | **new** |

Not modified: all Java main code (including both publishers), all `application.properties`, `compose.yaml`,
`compose.kafka-ha.yaml`, `.env`, `.env.example`, and the Step 1/2 documents.

Pre-change snapshot (copy + SHA-256, plus hashes of all other Kafka-related files at that moment):
`<local-backup-folder>/kafka-ha-step6-producer-reliability-snapshots/20261206-052945/`
