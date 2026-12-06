# Kafka HA — Step 7: Consumer Retry + Dead Letter Topics

**Status: IMPLEMENTED · BUILD-VERIFIED · NOT RUNTIME-TESTED**

Previous steps: [KAFKA_HA_CONNECTIVITY.md](KAFKA_HA_CONNECTIVITY.md) (Step 1),
[KAFKA_TOPIC_REPLICATION.md](KAFKA_TOPIC_REPLICATION.md) (Step 2),
[KAFKA_PRODUCER_RELIABILITY.md](KAFKA_PRODUCER_RELIABILITY.md) (Step 6).

Versions (from the resolved jars): Spring Boot **4.1.2**, spring-kafka **4.1.2**, kafka-clients **4.2.2**.

The retry and DLT behaviour lives in Java code (`KafkaConfig.kafkaErrorHandler` in Analytics-Service and
Smart-gateway-Service) and is the **same in standalone and HA mode**. Only the replication of the DLT topics
changes between modes.

---

## 1. Dead letter topics

| DLT topic | Source topic | Partitions | Created by | Standalone RF / min ISR | HA RF / min ISR |
|---|---|---|---|---|---|
| `gateway-configuration-events.DLT` | `gateway-configuration-events` (1 partition) | **1** | Smart-gateway-Service `KafkaConfig.gatewayConfigurationDltTopic` | 1 / broker default | 3 / 2 |
| `gateway-traffic-events.DLT` | `gateway-traffic-events` (3 partitions) | **3** | Analytics-Service `KafkaConfig.gatewayTrafficDltTopic` | 1 / broker default | 3 / 2 |

- Suffix is `.DLT` (`KafkaConfig.DLT_SUFFIX`). The spring-kafka default `-dlt` is **not** used.
- Partition mapping: source partition N goes to DLT partition N, so traffic partitions 0, 1, 2 map to 0, 1, 2.
  If the resolved DLT partition does not exist (for example a DLT topic someone created by hand with fewer
  partitions), `DeadLetterPublishingRecoverer` logs
  `Destination resolver returned non-existent partition …` and lets the producer choose the partition.
  The record still reaches the DLT; only the partition parity is lost.
- The DLT record keeps the original **key, value and headers** and gets the spring-kafka headers
  `kafka_dlt-original-topic`, `kafka_dlt-original-partition`, `kafka_dlt-original-offset`,
  `kafka_dlt-original-consumer-group`, `kafka_dlt-exception-fqcn`, `kafka_dlt-exception-cause-fqcn`,
  `kafka_dlt-exception-message` and `kafka_dlt-exception-stacktrace`.
- No application consumes the DLT topics. They are only for manual inspection and replay (§5, §6).

## 2. Analytics-Service (`gateway-traffic-events`, group `analytics-service`)

`TrafficEventConsumer.onTrafficEvent` → `TrafficIngestionService.ingest`.
Error handler: `DefaultErrorHandler(DeadLetterPublishingRecoverer, FixedBackOff(3000 ms, 5))`.

| Failure | Classification | Behaviour |
|---|---|---|
| Transient failure, e.g. MongoDB down (`DataAccessResourceFailureException` and any other RuntimeException) | retryable | **5 retries, 3 s apart** (6 deliveries in total), then published to `gateway-traffic-events.DLT` |
| Unreadable JSON → `InvalidTrafficEventException` | **not retryable** (`addNotRetryableExceptions`) | published to the DLT **immediately**, no retry |
| Missing or blank `eventId` → `InvalidTrafficEventException` | **not retryable** | published to the DLT **immediately**, no retry |
| Duplicate `eventId` (Mongo `DuplicateKeyException`) | not a failure | ignored inside `ingest`, offset committed as normal |

Retries are seeks: the record is redelivered from the same offset and is **not** committed while it is in
retry. The 3 s back-off sleeps on the consumer thread (5 × 3 s = 15 s, well below `max.poll.interval.ms`).

Since Step 7 Analytics **produces** (to its DLT) through the Spring Boot auto-configured `KafkaTemplate`
(`StringSerializer`). In HA mode it therefore gets the same producer settings as the other producers
(`acks=all`, `enable.idempotence=true`, see `compose.kafka-ha-apps.yaml`). Analytics sets no producer
timeouts, so the kafka-clients defaults apply (`max.block.ms` 60 s, `delivery.timeout.ms` 120 s): one DLT
attempt while all brokers are unreachable can hold the consumer thread for about 2 minutes.

## 3. Smart-gateway-Service (`gateway-configuration-events`, one random group per instance)

`ConfigurationEventConsumer.configurationChange` → `GatewayConfigurationLoader.refresh("kafka-event")`.
Error handler: `DefaultErrorHandler(DeadLetterPublishingRecoverer, FixedBackOff(0 ms, 9))`. This is the
unchanged spring-kafka default `SeekUtils.DEFAULT_BACK_OFF` (10 deliveries, no delay). The only difference
from before Step 7 is that the exhausted record now goes to the DLT instead of being logged and skipped.

### 3.1 A failed refresh does NOT go to the DLT

`GatewayConfigurationLoader.refresh(String)` catches every `RuntimeException`, logs
`Gateway configuration refresh (kafka-event) failed, keeping N existing route(s)` and **returns `false`**.
The listener ignores the return value and returns normally. As a result:

- Management down, HTTP timeouts (5 s), 401/403/5xx responses and a failed login **never reach the
  `DefaultErrorHandler`**: no retry, no DLT record, and the offset is committed.
- The **last good configuration is kept** (`RouteRegistry` / `ConsumerRegistry` are only swapped after both
  fetches succeed), so traffic keeps flowing.
- The **scheduled refresh** (`GatewayConfigurationLoader.scheduledRefresh`, every
  `gateway.config.refresh-interval-ms`, default 60 s) catches up once Management is back. The Kafka event is
  only a "something changed" signal, so losing it costs at most one refresh interval of staleness.

This is deliberate. Retrying 10 times with no delay against a Management service that is already down, then
dead-lettering a payload-free signal, would add load and no value.

`ConfigurationEventConsumerTest` pins this: `refresh()` returning `false` → the listener returns normally.

### 3.2 What does reach the gateway DLT

Only an **unexpected `RuntimeException`** that escapes the listener, for example one thrown outside the
loader's `try` block, or a future code change that lets one through. spring-kafka wraps it in
`ListenerExecutionFailedException`, retries it 9 times with no delay and then publishes it to
`gateway-configuration-events.DLT`. `ConfigurationEventConsumerTest` pins that such an exception propagates
unchanged out of the listener; `KafkaDeadLetterTest` pins the handler behaviour (9 retries → DLT).

## 4. RuntimeException vs `java.lang.Error`: Errors are NOT retried or dead-lettered

Verified against the spring-kafka **4.1.2** sources (`spring-kafka-4.1.2-sources.jar`):

1. `MessagingMessageListenerAdapter.invokeHandler` wraps a thrown **`Exception`** (checked or unchecked)
   in `ListenerExecutionFailedException`. It has no catch for `Error`, so an `Error` leaves the adapter
   unwrapped.
2. `KafkaMessageListenerContainer.ListenerConsumer.doInvokeRecordListener` only has
   `catch (RuntimeException e)` around the listener call. That is the only path into `invokeErrorHandler` →
   `DefaultErrorHandler` → `DeadLetterPublishingRecoverer`. An `Error` skips it.
3. The `Error` reaches the consumer loop in `ListenerConsumer.run`:
   `catch (Error e) { logger.error(e, "Stopping container due to an Error"); fatalError = true; wrapUp(e); throw e; }`.
4. `wrapUp` with `fatalError = true` does **not** run `commitPendingAcks()`. It calls the container's
   `emergencyStop`, closes the consumer and publishes `ConsumerStoppedEvent` with `Reason.ERROR`.

So for `OutOfMemoryError`, `StackOverflowError`, `NoClassDefFoundError`, `ExceptionInInitializerError` and
every other `Error`:

- **no retry, no back-off, and no DLT record**;
- the in-flight record's offset is **not committed** by that path, so it is redelivered after the container or
  application is restarted;
- the **listener container stops** and stays stopped until the application is restarted (or the container
  is restarted through `KafkaListenerEndpointRegistry`).

For the gateway, `refresh()` only catches `RuntimeException`, so an `Error` from the loader stops the
configuration listener of that instance. The scheduled refresh keeps running, so routes still converge
within 60 s; the instance just stops reacting to change events immediately. For Analytics, an `Error` stops
traffic ingestion on that container thread. Watch the logs for `Stopping container due to an Error`.

## 5. Inspecting DLT records (read-only)

Find the broker container first (`docker ps --format "{{.Names}}" | grep kafka`). The examples use the
names from the existing docs: standalone `fluxgateshield-kafka-1` (bootstrap `localhost:9092`), HA
`fluxgateshield-kafka-ha-1-1` (bootstrap `localhost:19092`).

```bash
# topic layout: partitions, replicas, ISR (expect 1 / 3 partitions)
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
  --describe --topic gateway-traffic-events.DLT
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:19092 \
  --describe --topic gateway-configuration-events.DLT

# how many records each DLT partition holds (end offsets)
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server localhost:19092 \
  --topic gateway-traffic-events.DLT

# print records WITH key, headers, partition and offset; stops after 20 records or 10 s idle.
# A throwaway group name keeps this separate from any real consumer group; nothing is replayed.
docker exec fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:19092 \
  --topic gateway-traffic-events.DLT --from-beginning --max-messages 20 --timeout-ms 10000 \
  --group dlt-inspect-$(date +%s) \
  --property print.key=true --property print.headers=true \
  --property print.partition=true --property print.offset=true --property print.timestamp=true
```

The headers tell you **why** each record failed (`kafka_dlt-exception-fqcn`, `kafka_dlt-exception-message`)
and **where it came from** (`kafka_dlt-original-partition`, `kafka_dlt-original-offset`). The numeric
original-partition/offset headers are binary (4-/8-byte big-endian) and print as unreadable bytes.
The other headers are text.

## 6. Manual replay (safe procedure)

There is **no automatic replay**. Replay is a deliberate operator action, done only after the cause is fixed.

### 6.1 Duplicate-processing warnings: read before replaying

- **Analytics, records that were stored partially.** `ingest` first inserts the raw log (`_id = eventId`), then
  increments the per-minute counters. If MongoDB failed **between** those steps, the raw log exists but the
  counters were never incremented. Replaying it hits `DuplicateKeyException` and is skipped, so the counters
  stay **under-counted**. Replay never **double-counts** an event whose raw log already exists.
- **Analytics, eventId deduplication only.** A record is a duplicate only if it has the **same `eventId`**.
  Never edit or regenerate `eventId` while repairing a record. That turns a safe replay into a double count.
- **Poison messages (`InvalidTrafficEventException`).** Replaying unchanged bad JSON, or an event that still has
  no `eventId`, sends it straight back to the DLT. Replay only records you have **corrected**, or drop them.
- **Gateway configuration events: do not replay.** The payload is ignored; any event only triggers a full
  reload, which the 60 s scheduled refresh does anyway. Replaying N records fires N full reloads against
  Management on **every** gateway instance (each instance has its own group, so all of them receive it).
  To force a reload, make any change in Management, or wait for the scheduled refresh.
- **Replay a range once.** Write down the DLT partition/offset range you replayed. There is no marker
  on a DLT record saying it was replayed.

### 6.2 Procedure (Analytics traffic events)

1. **Fix the cause first** (MongoDB healthy, bug deployed) and confirm with `docker logs` that Analytics is
   consuming normally again.
2. **Export** the records to replay (§5), one line per record as `key<TAB>value`, using
   `--property print.key=true --property key.separator=$'\t'` and **without** `print.headers` /
   `print.partition` / `print.offset`. Save the output to a file and review it by hand: remove records you
   do not want replayed and correct poison records.
3. **Produce the reviewed file back to the source topic** `gateway-traffic-events`, keeping the original key
   (the key is the organization id and decides the partition, so per-tenant ordering is kept):

   ```bash
   docker exec -i fluxgateshield-kafka-ha-1-1 /opt/kafka/bin/kafka-console-producer.sh \
     --bootstrap-server localhost:19092 --topic gateway-traffic-events \
     --property parse.key=true --property key.separator=$'\t' < replay.tsv
   ```

   The `kafka_dlt-*` headers are deliberately **not** copied back. A record that fails again gets fresh DLT
   headers.
4. **Verify**: Analytics logs show no new `sending to DLT` warnings for the replayed records; the DLT end
   offsets (§5) did not grow; the Mongo request log contains the replayed `eventId`s.
5. **Record** the replayed DLT range (topic, partition, first and last offset) in the operations log. The
   records stay in the DLT until normal retention removes them; do not delete or truncate the topic.

## 7. Tests

| Service | Test | What it pins |
|---|---|---|
| Analytics | `KafkaDeadLetterTest` (8) | 3000 ms / 5 retries; transient → 5 retries → DLT with original key/value/headers; invalid JSON / missing eventId → DLT at once; failed DLT send → not recovered, record seeked back, full retry cycle restarts; partitions 0/1/2 → DLT 0/1/2; non-existent DLT partition → producer chooses |
| Analytics | `KafkaConfigTest`, `KafkaProducerReliabilityTest`, `TrafficEventConsumerTest` | DLT topic 3 partitions, RF 1 standalone / 3 HA; Analytics producer acks=all + idempotence in HA; consumer throws `InvalidTrafficEventException` for poison messages and propagates Mongo failures |
| Gateway | `KafkaDeadLetterTest` (3) | 0 ms / 9 retries (= `SeekUtils.DEFAULT_BACK_OFF`); unexpected RuntimeException → 9 retries → DLT partition 0; failed DLT send → not recovered, never committed |
| Gateway | `ConfigurationEventConsumerTest` (3) | `refresh()` = `false` or `true` → listener returns normally (nothing reaches the error handler); RuntimeException from the loader → propagated unchanged |
| Gateway | `KafkaConfigTest`, `KafkaProducerReliabilityTest` | DLT topic 1 partition, RF 1 standalone / 3 HA; producer settings |

The tests drive the real `DefaultErrorHandler` and `DeadLetterPublishingRecoverer` with mocked
consumer, container and `KafkaOperations`. None of them connects to Kafka. `Error` handling (§4) is
container-level behaviour and is documented from the library source, not unit-tested here.
