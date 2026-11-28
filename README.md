# Muninn

[![CI](https://github.com/andersoncrs5/muninn/actions/workflows/ci.yml/badge.svg)](https://github.com/andersoncrs5/muninn/actions/workflows/ci.yml)

> In Norse mythology, Muninn ("memory") is one of Odin's two ravens. Every day it flies across the
> world and returns to tell him what happened.

**Muninn is a Change Data Capture connector for PostgreSQL, built from scratch.** It reads the
write-ahead log through the logical replication protocol, decodes `pgoutput` messages by hand,
and materializes read models in a separate database, with exact resumption by LSN and idempotent
application.

No Debezium. No Kafka Connect. No ready-made CDC framework. Decoding the replication stream is the
point of the project.

---

## The problem

A screen like "my orders" needs the customer name, the order total, the number of items and the
payment status. Against a normalized schema, that is a four-table join with `SUM` and `COUNT` on
every read, running on the same database that receives the writes.

Muninn keeps a denormalized `read.order_summary` table (one row per order, already computed) and a
`read.customer_metrics` aggregate in a separate database, updated from the WAL as changes commit.
Reads become a single-row lookup that never touches the source.

The hard part is not reading the WAL. It is **proving** that the projections stay correct when the
process crashes mid-transaction, the network drops, an event arrives twice, or the schema changes
while the stream is running.

---

## Status

| Phase | Scope | Status |
|---|---|---|
| 0 | Infrastructure, replication slot, raw stream | ✅ Done |
| 1 | `pgoutput` decoder, validated against `test_decoding` | 📋 Next |
| 2 | Transaction buffering, idempotent application | 📋 |
| 3 | Exact resumption by LSN, graceful shutdown | 📋 |
| 4 | Consistent initial snapshot | 📋 |
| 5 | Reconnection, dead letters, schema evolution | 📋 |
| 6 | Parallel application with per-key ordering | 📋 |
| 7 | Reconciliation job | 📋 |

---

## Architecture

```
Source PostgreSQL ──WAL──► pgoutput ──► replication slot
                                            │  push stream
                                            ▼
              ┌───────────────────────── Muninn ─────────────────────────┐
              │ ReplicationLoop ─► Decoder ─► TransactionBuffer          │
              │ (dedicated thread)            (emit on COMMIT only)      │
              │                                     │                    │
              │                     ONE sink transaction:                │
              │                     projections + confirmed offset       │
              │                                     │                    │
              │ LSN feedback ◄──── only after the sink commit            │
              └─────────────────────────────────────┬────────────────────┘
                                                    ▼
                                          Sink PostgreSQL (read, cdc)
```

Modular monolith with hexagonal boundaries. The domain modules are plain Java; Quarkus is used
only in adapters and in the application module.

Details: [`docs/architecture.md`](docs/architecture.md).

---

## Quick start

**Requirements:** Docker with Compose v2.17+, JDK 25.

```bash
make env     # creates .env from .env.example
make up      # source (wal_level=logical) + sink PostgreSQL
make check   # verifies wal_level, publication and replicator role
make dev     # runs Muninn in Quarkus dev mode
```

`make help` lists every target.

---

## Phase 0 demo: raw bytes from the WAL

On startup, Muninn creates the replication slot through the replication protocol (or reuses it)
and starts streaming:

```
Slot 'muninn_slot' criado; consistent_point=0/1999A28, snapshot=00000003-00000002-1
Streaming iniciado no slot 'muninn_slot' a partir de 0/1999A28
```

In another terminal, insert a row in the source:

```bash
make psql-source
```

```sql
INSERT INTO shop.customers (name, email) VALUES ('Ana Lima', 'ana@example.com');
```

The app logs one hexdump per `pgoutput` message: `B` (Begin), `R` (Relation, only the first time
the table appears in the session), `I` (Insert) and `C` (Commit):

```
lsn=0/199BE28 tipo=I (Insert) bytes=115
00000000  49 00 00 40 04 4e 00 05  74 00 00 00 01 34 74 00  |I..@.N..t....4t.|
00000010  00 00 08 41 6e 61 20 4c  69 6d 61 74 00 00 00 0f  |...Ana Limat....|
...
```

Inspect the slot and the replication lag:

```bash
curl -s localhost:8080/admin/replication | jq
```

Example output (values vary):

```json
{
  "currentWalLsn": "0/199C1E0",
  "configuredSlot": "muninn_slot",
  "configuredSlotExists": true,
  "slots": [
    {
      "name": "muninn_slot",
      "plugin": "pgoutput",
      "type": "logical",
      "database": "shop",
      "active": true,
      "restartLsn": "0/1999A28",
      "confirmedFlushLsn": "0/1999A60",
      "walStatus": "reserved",
      "lagBytes": 1920,
      "retainedWalBytes": 1976
    }
  ]
}
```

- `lagBytes`: how far behind the connector is (`current - confirmed_flush_lsn`).
- `retainedWalBytes`: how much WAL the slot prevents the source from recycling
  (`current - restart_lsn`). This is the number that fills the source disk if the connector stays
  down.

> In phase 0 the connector does not report LSN feedback yet, so the slot does not advance and every
> restart replays from the same position. This is resolved in phase 3.

The same flow is verified automatically by `Phase0AcceptanceIT`.

---

## Guarantees

_To be written as phases 2–6 land._ The target model is **at-least-once transport + idempotent
application = effectively exactly-once effect on the projections**, with ordering guaranteed **per
key**, not globally. See [`docs/GUARANTEES.md`](docs/GUARANTEES.md).

---

## Benchmarks

_Not measured yet._ Every number in this section will come with the exact command that reproduces
it. Planned measurements:

- events per second by apply batch size (1, 10, 100, 1000)
- lag under a write burst and lag recovery time
- effect of 1, 2, 4 and 8 parallel workers
- WAL bytes per `UPDATE` with `REPLICA IDENTITY FULL` vs `DEFAULT`

---

## Testing

```bash
make build   # unit tests (*Test)
make it      # unit + integration tests with Testcontainers (*IT), requires Docker
```

Integration tests run against `postgres:16-alpine` with `wal_level=logical`, the same image and
flags as the local environment.

---

### Old row image

`OldImage` is a sealed type with three cases, because pgoutput sends the old row in three
distinct ways: nothing (`None`: UPDATE under `REPLICA IDENTITY DEFAULT` that kept the key),
key only (`Key`, tuple `K`: non-key columns arrive as NULL meaning *not sent*, so `Key.get`
rejects them), or the full row (`Full`, tuple `O`: `REPLICA IDENTITY FULL`).

---

## Documentation

| Document | Content |
|---|---|
| [`docs/architecture.md`](docs/architecture.md) | Modules, ports, runtime model, LSN semantics |
| [`docs/GUARANTEES.md`](docs/GUARANTEES.md) | Delivery model, ordering scope, failure modes |
| [`docs/LIMITATIONS.md`](docs/LIMITATIONS.md) | What the project does not solve, and why |
| [`docs/adr/`](docs/adr/) | Architecture Decision Records |

---

## Tech stack

Java 25 · Quarkus 4 · pgjdbc replication API · PostgreSQL 16 (`pgoutput`) · Flyway ·
Micrometer + Prometheus · OpenTelemetry · Testcontainers + Toxiproxy · Docker Compose