# ADR 0008: Static configuration in v1, control plane deferred to v2

- **Status:** Accepted
- **Date:** 2026-11-27
- **Phase:** 0

## Context

A natural evolution of a CDC connector is to let users register sources and destinations at
runtime through an API, instead of configuration files. This was considered before any code was
written, together with two related ideas: reading the WAL on a fixed interval driven by a
scheduler, and connecting several source databases to one sink.

Relevant facts:

- Logical replication is a **push stream**. The connection stays open and the server sends
  changes as they happen, plus keepalives that require timely replies.
- **LSNs from different servers are not comparable.** An LSN is a position in one server's WAL.
- The project's explicit non-goals include multiple source databases and authentication beyond a
  simple admin token.

## Options

### Option A: Read the WAL on a schedule (for example, every minute)

A scheduler connects, reads pending changes and disconnects.

- **Pros:** simple mental model.
- **Cons:** latency grows from milliseconds to the polling interval; every cycle pays the
  handshake and rebuilds the relation cache; WAL accumulates between cycles, producing sawtooth
  lag; keepalive handling and LSN feedback lose their purpose. Rejected.

### Option B: Dynamic control plane in v1

An API stores pipeline definitions in a database. A reconciliation loop compares desired and
actual state every few seconds and starts or stops pipelines, each streaming continuously.
Per-pipeline leases prevent two instances from consuming the same slot.

- **Pros:** runtime configuration; natural fit for multiple sources; leases also provide
  active/passive high availability.
- **Cons:** roughly an extra phase of work before any guarantee is proven; requires credential
  handling (references, not stored passwords) and authentication, which is out of scope; every
  LSN guard, offset and projection key must be scoped by source.

### Option C: Static configuration in v1, with extension points for v2

One pipeline, defined in `application.properties`. The code is shaped so that a control plane can
be added later as a new adapter and module, without rewriting the core.

- **Pros:** all effort goes into the guarantees the project exists to prove; the path to v2
  stays open at low cost.
- **Cons:** no runtime configuration in v1; extension points add a small amount of indirection
  before they are needed.

## Decision

**Option C: static configuration in v1, control plane deferred to v2.**

Polling the WAL is rejected outright because it contradicts how logical replication works. A
control plane is a valid evolution, but implementing it before the core guarantees (no loss, no
duplication, correct ordering) are proven would invert the project's priorities.

The extension points kept from the start are:

1. **`PipelineDefinition` + `PipelineDefinitionProvider`.** v1 provides a single definition from
   configuration; v2 can read definitions from a database.
2. **Factories instead of singletons** for the replication source, the decoder and the sink, so
   each pipeline gets its own connection, slot and decoder. The decoder in particular must not be
   a singleton: its relation cache is per-replication-session state.
3. **`source_id` and `pipeline_id` columns in every sink table from the first migration**, set to
   `'default'` in v1, so LSN guards and offsets are always scoped by source.

## Consequences

- **Positive:**
  - v1 stays inside the project's stated scope.
  - A v2 control plane becomes a new `muninn-control` module (API, reconciler, leases, history)
    plus a database-backed `PipelineDefinitionProvider`, with no change to the decoder or the
    projection rules.
  - Adding `source_id` later would require changing primary keys on populated tables; adding it
    now costs one column.
- **Negative:**
  - A small amount of indirection exists before it is needed.
- **Implementation status:**
  - Phase 0 uses `SourceConnection` built from configuration and a single `ReplicationLoop`.
  - `PipelineDefinition`, the provider and the factories land with the engine (phases 2 and 3).
  - `source_id` and `pipeline_id` land with the first sink migration (phase 2).
- **Follow-ups:**
  - Record the control plane, multiple sources and credential handling as v2 items in
    `LIMITATIONS.md`.