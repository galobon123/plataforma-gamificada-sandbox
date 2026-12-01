# Outbox relay

How an execution result leaves the `api` and reaches Kafka without being lost or published twice by mistake.
This page explains the runtime behavior of `OutboxRelay`; the design rationale of the pattern is in
`docs/architecture/grading-pipeline-protocol-b.md` (section 4).

## What it does

When an execution finishes, the `api` writes the `ExecutionCompleted` event into the `outbox_messages` table in the
same database transaction that closes the execution. A scheduled component, the relay, then reads the pending rows and
publishes them to Kafka. The row is marked `published_at` only after the broker confirms the write.

Delivery is **at-least-once**: if the process dies after Kafka confirmed but before `published_at` is written, the next
cycle publishes the row again. Consumers must deduplicate by `event_id`. A retried row keeps the same `event_id`
because it is taken from the `id` of the stored event, not generated at publish time.

## One cycle

```text
relayPendingMessages()                       every app.outbox.relay.fixed-delay-ms (default 3000)
  1. short transaction: SELECT pending rows ... SKIP LOCKED, LIMIT batch-size
  2. for each row, OUTSIDE any transaction:
       - skip it if it is QUARANTINED
       - build the six-field platform envelope and publish to Kafka, wait for the confirmation
       - CONFIRMED  -> short transaction: markPublished(published_at = now)
       - not confirmed (broker down) -> stop the whole cycle; the rest of the batch stays pending
       - REJECTED (broker refused this record) -> transient failure of this row only, keep going
```

Why the transactions are so short: the network call to Kafka can take as long as the confirmation timeout. Holding a
database connection and a row lock for that time would starve the HikariCP pool, so the read and the `published_at`
update each run in their own bounded transaction and the publish happens between them (issue 250).

`SKIP LOCKED` lets two `api` replicas run the relay at once without picking the same rows.

## Two kinds of failure

The relay distinguishes a row that can never succeed from one that failed for a reason that may pass.

| Failure | Examples | What happens | Counts toward `max-attempts` |
| --- | --- | --- | --- |
| Contract violation (`OutboxContractViolationException`) | payload is not valid JSON, `data.executionId` missing, row has no organization | `attempts` is incremented; on reaching `max-attempts` the row is **quarantined permanently** | yes |
| Transient | Kafka rejected the record, any unexpected exception, broker did not confirm | row stays `PENDING`, `transient_failures` is incremented and `next_retry_at` is stored | no |

Keeping them apart matters: a corrupt row would otherwise be retried forever, while a Kafka outage must never push
healthy rows into quarantine.

### Retry backoff for transient failures

The wait before the next attempt of a row is `initial * 2^(n-1)`, capped at `max`, where `n` is the number of
consecutive transient failures. With the defaults (5 s initial, 300 s cap) the waits are 5 s, 10 s, 20 s, 40 s, 80 s,
160 s, then 300 s. A very large `n` saturates at the cap instead of overflowing.

### Quarantine

A quarantined row has `status = QUARANTINED` and a `quarantined_at` timestamp plus the last error. The relay never
touches it again; an operator has to inspect it and decide what to do. Quarantine state is persisted, so a restart does
not give a poison row new attempts.

## Durable context

The organization and the W3C `traceparent` are stored in columns of the row, not only inside the JSON payload. Before
publishing, `OutboxDurableContext` rebuilds the event with the **row's** organization and trace context. A row without
an organization is a contract violation, because every Kafka message must be attributable to an organization.

## Message format

- The Kafka value is the platform envelope: `event_id`, `event_type`, `event_version`, `timestamp`, `producer`,
  `payload` and `organization_id`.
- JSON keys of the Kafka message are `snake_case`. The stored outbox payload is still `camelCase` and is translated at
  publish time, so existing rows never need a migration.
- Only `ExecutionCompleted` rows are relayed. Rows of other types (for example `WorkRequested` from the retired RabbitMQ
  queue) are not returned by the repository query and stay unpublished.

## Configuration

| Property | Default | Meaning |
| --- | --- | --- |
| `app.outbox.relay.enabled` | `true` (when missing) | Set to `false` in tests that must not publish to a real broker. |
| `app.outbox.relay.fixed-delay-ms` | `3000` | Pause between the end of one cycle and the start of the next. |
| `app.outbox.relay.batch-size` | `100` | Most rows read per cycle. Must be positive. |
| `app.outbox.relay.max-attempts` | `5` | Contract failures before quarantine. Must be positive. |
| `app.outbox.relay.retry-initial-delay-ms` | `5000` | Wait after the first transient failure. Must be positive. |
| `app.outbox.relay.retry-max-delay-ms` | `300000` | Cap of the wait; must not be lower than the initial delay. |
| `app.kafka.producer-id` | platform default | Value of `producer` in the envelope. |

Invalid values fail at startup with an `IllegalArgumentException` that names the property.

## Operating it

- **Rows are piling up**: check broker reachability first. When the broker does not confirm, the relay stops each cycle
  at the first row, so a backlog is the expected symptom of an outage and drains by itself afterwards.
- **A row is stuck in `PENDING` with a growing `transient_failures`**: read `last_error`; Kafka is rejecting that
  specific record.
- **A row is `QUARANTINED`**: its payload or organization is invalid. Fix the data and reset the row deliberately; do
  not lower `max-attempts` to push it through.
- The relay records a publish-failure metric through `OutboxRelayMetrics` for every contract violation, transient
  failure and unconfirmed publish.

## Related code

- `executions/adapter/OutboxRelay.java`: the cycle and the failure routing.
- `executions/adapter/OutboxRetryBackoff.java`: the exponential wait.
- `executions/adapter/OutboxPoisonRows.java`: attempt counting and persistent quarantine.
- `executions/adapter/OutboxDurableContext.java`: organization and trace context from the row.
