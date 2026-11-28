# Architecture

Muninn is a Change Data Capture (CDC) connector that reads the PostgreSQL write-ahead log (WAL)
through the **logical replication protocol**, decodes the `pgoutput` messages by hand, and
materializes read models (projections) in a separate database, with exact resumption by LSN and
idempotent application.

No Debezium, no Kafka Connect, no ready-made CDC framework: decoding the replication stream is
the core of the project.

> **Status legend:** ✅ implemented · 🚧 in progress · 📋 planned

---

## 1. High-level flow

```
 ┌──────────────────────┐
 │  Source PostgreSQL   │   wal_level=logical
 │  schema: shop        │   publication: muninn_pub
 └──────────┬───────────┘
            │ WAL ──► pgoutput ──► replication slot (muninn_slot)
            │                       (push stream, single consumer)
            ▼
 ┌──────────────────────────────────────────────────────────────┐
 │                          Muninn                              │
 │                                                              │
 │  ReplicationLoop ──► WalDecoder ──► TransactionBuffer        │
 │  (dedicated thread)  (pgoutput)     (emit only on COMMIT)    │
 │                                            │                 │
 │                                            ▼                 │
 │                                   Projectors (pure domain)   │
 │                                            │                 │
 │                                            ▼                 │
 │                        ProjectionSink: ONE transaction with  │
 │                        projections + confirmed offset        │
 │                                            │                 │
 │  FeedbackController ◄──────────────────────┘                 │
 │  (report flushed LSN only after the sink commit)             │
 └──────────────────────────────┬───────────────────────────────┘
                                ▼
                    ┌──────────────────────┐
                    │  Sink PostgreSQL     │
                    │  schemas: read, cdc  │
                    └──────────────────────┘
```

**Delivery model:** at-least-once transport + idempotent application = effectively exactly-once
effect on the projections. See [`GUARANTEES.md`](GUARANTEES.md).

---

## 2. Architectural style

**Modular monolith with hexagonal boundaries** (ADR 0001).

- One deployable (`muninn-app`), split into Maven modules whose dependencies are enforced by the
  compiler, not by convention.
- The domain core (`core`, `decoding`, `projection`, `engine`) is **plain Java with no framework
  dependency**. Quarkus exists only in adapters and in the application module.
- Ports live in `muninn-core`. Adapters implement them. The engine knows only the ports.

### Why a monolith and not services

A logical replication slot accepts **one consumer at a time**, so the read side cannot scale
horizontally no matter how the code is split. Scaling happens on the apply side (keyed workers,
phase 6) and, in the future, by cutting the process at the `engine ↔ sink` boundary with a
broker in between. The module layout keeps that seam explicit so the cut is mechanical.

---

## 3. Modules

| Module | Kind | Responsibility | Status |
|---|---|---|---|
| `muninn-core` | plain Java | Shared language: `Lsn`, events, relation schema, pipeline definition, ports, errors | ✅ `Lsn`, `SourceConnection`, errors · 📋 events, ports |
| `muninn-decoding` | plain Java | `pgoutput` decoder, relation cache, schema evolution policy | 📋 phase 1 |
| `muninn-projection` | plain Java | Projection rules (`order_summary`, `customer_metrics`), independent of storage | 📋 phase 2 |
| `muninn-engine` | plain Java | Transaction buffer, keyed dispatch, low-water mark, pipeline lifecycle | 📋 phases 2, 3, 6 |
| `muninn-replication` | pgjdbc | Replication connection, slot management, read loop, LSN feedback | ✅ connection, slot, raw loop · 📋 feedback |
| `muninn-sink-postgres` | Quarkus | Projection sink, offset store, dead-letter store, Flyway migrations | 📋 phase 2 |
| `muninn-snapshot` | pgjdbc | Consistent initial load from the exported snapshot | 📋 phase 4 |
| `muninn-reconciliation` | Quarkus | Bucketed source vs. projection comparison and resync | 📋 phase 7 |
| `muninn-admin` | Quarkus | Admin REST endpoints and health checks | 🚧 phase 0 |
| `muninn-app` | Quarkus | Configuration, wiring, bootstrap. Only module with the Quarkus plugin | 🚧 phase 0 |
| `muninn-testkit` | test support | Testcontainers setup, Toxiproxy, `test_decoding` oracle, generators, sink contract tests | ✅ containers · 📋 rest |
| `muninn-decoding` | pgoutput protocol decoder: bytes in, domain events out. Depends only on `muninn-core`; no driver, no framework. |

### Dependency rules

```
                         muninn-core
   ┌──────────┬──────────┬────┴─────┬────────────┬──────────┬───────────┐
decoding  projection   engine   replication  sink-postgres snapshot  reconciliation / admin
                                                  │
                                           (uses projection)
   └──────────┴──────────┴──────────┴────────────┴──────────┴───────────┘
                                 muninn-app
```

1. Every module may depend on `muninn-core`. `muninn-core` depends on nothing but the JDK.
2. **Adapters never depend on other adapters.** The single exception is
   `sink-postgres → projection`, because `projection` is pure domain logic, not an adapter.
3. `muninn-engine` must not import `org.postgresql` or `io.quarkus`.
4. Only `muninn-app` depends on all modules; nothing depends on `muninn-app`.
5. `muninn-testkit` is a `test`-scope dependency only.

Rules 2–4 are checked by ArchUnit tests in `muninn-app` (📋 phase 8).

---

## 4. Ports

| Port | Responsibility | Primary adapter |
|---|---|---|
| `ReplicationSourcePort` | Open the slot, read the stream, send LSN feedback | `muninn-replication` |
| `WalDecoderPort` | WAL bytes → domain `ChangeEvent`s | `PgOutputDecoder` (`TestDecodingDecoder` as test oracle only) |
| `ProjectionSinkPort` | Apply a batch of events transactionally **and** persist the offset | `PostgresProjectionSink` |
| `OffsetStorePort` | Read the last confirmed LSN at startup | `PostgresOffsetStore` |
| `SnapshotPort` | Consistent initial load | `muninn-snapshot` |
| `DeadLetterPort` | Store poison events with raw payload, LSN, error and attempt | `PostgresDeadLetter` |
| `PipelineDefinitionProvider` | Where pipeline definitions come from | `StaticPipelineDefinitionProvider` (v1) |

### The offset rule is enforced by the port shape

The non-negotiable rule is: **the offset never advances without the corresponding projection
being durable.** Instead of relying on discipline, the port makes the violation impossible:

- `ProjectionSinkPort.apply(batch, upToLsn)` writes projections and the offset in the same
  database transaction.
- `OffsetStorePort` exposes only a read (`lastCommitted()`), used at startup.
- The engine has **no method** to "save the offset" separately.

---

## 5. Runtime model

### Threads

| Thread | Purpose | Status |
|---|---|---|
| `muninn-replication-<slot>` | Dedicated platform thread running the blocking replication loop. Never runs on the Quarkus event loop | ✅ |
| Apply workers (N) | Keyed parallel application, partitioned by primary key hash | 📋 phase 6 |
| Scheduler | Reconciliation job | 📋 phase 7 |

### Read loop without busy-waiting ✅

The loop uses `PGReplicationStream.readPending()`, which returns immediately (`null` when there is
no data), instead of the blocking `read()`. This keeps the loop in control: it can observe a stop
request and, from phase 3 on, send LSN feedback at the right time.

When `readPending()` returns `null`, the thread sleeps with an **adaptive backoff**: 1 ms,
doubling up to 50 ms while idle, reset to 1 ms on the next message.

| Situation | Effect |
|---|---|
| Burst of writes | Near-zero added latency (backoff stays at 1 ms) |
| Idle stream | Near-zero CPU |
| Worst case | Up to 50 ms extra latency for the first message after an idle period |

Stop requests are observed within one backoff cycle (≤ 50 ms), which is verified by
`ReplicationLoopIT.paraRapidamenteQuandoOcioso`.

### Loop states ✅

```
NEW ──start()──► STARTING ──stream open──► STREAMING ──stop()──► STOPPED
                    │                          │
                    └──────── error ───────────┴──────────────► FAILED (cause kept)
```

An exception thrown by the message handler moves the loop to `FAILED` with the cause retained.
Nothing is swallowed. Reconnection with exponential backoff and jitter arrives in phase 5.

---

## 6. Connections

Muninn opens three distinct kinds of connections, and they must never be mixed.

| Connection | Purpose | How it is created |
|---|---|---|
| **Replication** (source) | Read the WAL through the slot | `DriverManager`, **outside any pool**, with `replication=database`, `preferQueryMode=simple`, `assumeMinServerVersion=9.4` |
| **Source, regular** | Snapshot, admin queries (`pg_replication_slots`), reconciliation | Agroal datasource `source` |
| **Sink** | Projections, offset, dead letters | Agroal datasource `sink` |

Each connection sets a distinct `ApplicationName` (`muninn-replication`, `muninn-source`,
`muninn-sink`) so it can be identified in `pg_stat_activity` and `pg_stat_replication`.

### Least privilege

| Role | Database | Privileges |
|---|---|---|
| `muninn_replicator` | source | `LOGIN REPLICATION`, `SELECT` on `shop`, `pg_monitor`. **Cannot write to the source.** |
| `muninn_sink` | sink | Owner of schemas `read` and `cdc` |

The publication is created by the database administrator, not by the connector.

---

## 7. Replication slot lifecycle ✅

The slot is created **by the application through the replication protocol**
(`CREATE_REPLICATION_SLOT ... LOGICAL pgoutput`), not by SQL in an init script. Only the
protocol command exports a snapshot, which phase 4 needs for a gap-free initial load.

`SlotManager.ensureSlot` performs, in order:

1. Verify `wal_level = logical`.
2. Verify the publication exists.
3. Look up the slot. If it exists, validate that it is `logical`, uses `pgoutput`, and belongs
   to the configured database. A slot with the right name and the wrong plugin fails loudly.
4. If it does not exist, create it and return the `consistent_point` and the snapshot name.
5. If another instance created it concurrently (`SQLSTATE 42710`), treat it as existing.

All checks run **before** creation because **an exported snapshot is only valid while the
connection that created the slot stays open and executes no other command.**

The result is a sealed type, so callers must handle both cases:

```java
sealed interface SlotStatus {
    record Created(String slotName, Lsn consistentPoint, String snapshotName) implements SlotStatus { }
    record Existing(String slotName, Lsn confirmedFlushLsn, boolean active) implements SlotStatus { }
}
```

### Operational risk: an unconsumed slot retains WAL

While the connector is down, the slot keeps the source from recycling WAL. If it never comes
back, the source disk fills up. Mitigations: lag-in-bytes metric
(`pg_current_wal_lsn() - confirmed_flush_lsn`), Prometheus alert, and a degraded health check
(📋 phases 0 and 8).

---

## 8. LSN semantics

### The `Lsn` type ✅

An LSN is a **64-bit unsigned** position in the WAL, written as two hexadecimal halves:
`16/B374D848`. It is modeled as a `record Lsn(long value)`:

- All comparisons use `Long.compareUnsigned`. `FFFFFFFF/FFFFFFFF` maps to a negative `long`,
  and a naive comparison would rank it below `0/1`.
- `toString()` produces the PostgreSQL 16 format (`%X/%X`). `parse()` also accepts lowercase and
  zero-padded input.
- `0/0` is PostgreSQL's `InvalidXLogRecPtr`, exposed as `Lsn.INVALID`.
- `muninn-core` does not depend on pgjdbc; conversion to and from `LogSequenceNumber` happens in
  `muninn-replication`.
- Persisted in the sink as the native `pg_lsn` type, which is comparable in SQL and human-readable.

### Header LSN vs. commit LSN ✅ (verified by test)

Every message in the stream carries an LSN in its `XLogData` header. **That LSN is not suitable
for confirming progress.** Observed behavior, verified by
`ReplicationLoopIT.lsnDoCabecalhoSegueOWalExcetoEmMensagensDeMetadado`:

| Message | Header LSN |
|---|---|
| `B` Begin | `0/194FCA8` |
| `R` Relation | **`0/0`** |
| `I` Insert | `0/194FCA8` |
| `C` Commit | `0/194FDC0` |
| `B` Begin | `0/194FDC0` |
| `I` Insert | `0/194FDC0` |
| `C` Commit | `0/194FE78` |

- **Metadata messages (`Relation`, `Type`) carry `0/0`.** They are generated by `pgoutput`
  itself, not by a WAL record.
- **Header LSNs repeat** between messages and are therefore not strictly increasing.

Consequently, the LSN written to `cdc.offsets` and reported to the source (phase 3) comes from
**inside the payload** of `Begin` (`final_lsn`) and `Commit` (`commit_lsn`, `end_lsn`), decoded
in phase 1. The header LSN is used only for logging and diagnostics.

---

## 9. Transactions and idempotency 📋

- Events are buffered per transaction and released only on `Commit`. Consumers never observe a
  partial transaction. Aborted transactions never reach the stream at all (verified in phase 0
  by `ReplicationLoopIT.transacaoComRollbackNaoGeraMensagens`).
- Projections use an upsert guarded by a monotonic LSN:

  ```sql
  INSERT INTO read.order_summary (...) VALUES (...)
  ON CONFLICT (source_id, order_id) DO UPDATE SET ...
  WHERE read.order_summary.source_lsn < EXCLUDED.source_lsn;
  ```

- The aggregate projection (`customer_metrics`) is not naturally idempotent (sums). Its strategy
  is decided in ADR 0004.
- Unchanged TOAST values (`u` marker) must preserve the existing value in the sink, never
  overwrite it with `NULL`.

---

## 10. Configuration

- `application.properties` defines the shape; environment variables supply the values.
- Secrets have **no default** outside the `%dev` profile, so a missing value fails at startup.
- `@ConfigMapping` validates configuration at startup.
- Plain-Java modules never read Quarkus configuration. `muninn-app` maps configuration into
  records (`SourceConnection`) and passes them in.
- `SourceConnection.toString()` masks the password.

Local values live in `.env` (git-ignored); `.env.example` documents every variable.

---

## 11. Extension points for v2 (ADR 0008)

Version 1 runs a **single static pipeline** from configuration. Two cheap decisions keep the
door open for a dynamic control plane later:

1. **`PipelineDefinition` + `PipelineDefinitionProvider`.** v1 returns one definition built from
   `application.properties`; v2 can read definitions from a database without touching the engine.
2. **Factories instead of singletons** for the source, decoder and sink. Each pipeline gets its
   own connection, slot and **its own decoder instance**, because the relation cache is
   per-replication-session state. A singleton decoder would mix schemas across sources.
3. **`source_id` and `pipeline_id` in every sink table from the first migration**, with the
   value `'default'` in v1. LSNs from different servers are not comparable, so every LSN guard
   and offset is scoped by source.

Out of scope for v1: control-plane API, multiple sources, incremental (DBLog-style) snapshots,
non-Postgres sinks. See [`LIMITATIONS.md`](LIMITATIONS.md).

---

## 12. Testing strategy

| Layer | Tooling | Runs on |
|---|---|---|
| Unit (pure modules) | JUnit 5, AssertJ, jqwik | `./mvnw verify` (`*Test`) |
| Integration | Testcontainers (`postgres:16-alpine` with `wal_level=logical`) | `./mvnw verify -DskipITs=false` (`*IT`) |
| Fault injection | Toxiproxy | 📋 phase 5 |
| Sink contract | Abstract `SinkContractTest` every sink must pass | 📋 phase 2 |
| Property-based | jqwik, 200 random operations vs. direct recomputation | 📋 phase 8 |
| Architecture | ArchUnit, module boundary rules | 📋 phase 8 |

The test containers use the same image and flags as `ops/compose/docker-compose.yml`, so tests
and the local environment behave the same way.

---

## 13. Repository layout

```
muninn/
├── pom.xml                 # parent: versions, plugins, module list
├── Makefile                # up, down, reset, check, psql-*, build, it
├── docs/                   # this file, GUARANTEES, LIMITATIONS, ADRs
├── ops/
│   ├── compose/            # source + sink PostgreSQL, init scripts
│   ├── prometheus/         # scrape config and alerts
│   └── grafana/            # versioned dashboards
├── bench/                  # load generators, scripts, raw results
└── modules/                # one Maven module per row in section 3
```

---

## 14. Architecture Decision Records

| ADR | Decision | Status |
|---|---|---|
| [0001](adr/0001-monolito-modular.md) | Modular monolith with hexagonal boundaries | Accepted |
| [0002](adr/0002-pgoutput-vs-wal2json.md) | `pgoutput` vs. `wal2json` | 📋 phase 1 |
| [0003](adr/0003-onde-guardar-offset.md) | Offset stored with projections, same transaction, `pg_lsn` | Accepted |
| [0004](adr/0004-idempotencia-agregado.md) | Aggregate idempotency strategy | 📋 phase 2 |
| [0005](adr/0005-paralelismo-ordenacao.md) | Parallelism and per-key ordering | 📋 phase 6 |
| [0006](adr/0006-politica-dlq.md) | Dead-letter policy | 📋 phase 5 |
| [0007](adr/0007-snapshot-bloqueante-vs-incremental.md) | Blocking vs. incremental snapshot | 📋 phase 4 |
| [0008](adr/0008-config-estatica-vs-plano-de-controle.md) | Static configuration (v1) vs. control plane (v2) | Accepted |
| [0009](adr/0009-representacao-dos-valores.md) | Column values as raw text with on-demand typed conversion; session output settings pinned | Accepted |
| [0010](adr/0010-wal-samples.md) | Captured WAL samples as test fixtures | Accepted |