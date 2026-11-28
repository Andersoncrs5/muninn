# ADR 0010: Captured WAL samples as test fixtures

- **Status:** Accepted
- **Date:** 2026-11-28
- **Phase:** 1

## Context

Until F1.6 the decoder was tested only with payloads built by hand from the protocol
documentation. That proves the decoder follows *our reading* of the spec, not what PostgreSQL
actually sends. Integration tests against a live server prove it, but are slow and need Docker.

## Decision

1. **Format:** line-based text (`.walsample`). Header lines `# key: value` (scenario, description,
   PostgreSQL version, capture time, the SQL that produced it); one message per line as
   `LSN TYPE HEX`. Reviewable in a pull request, diffable, no parser dependency.
2. **Capture through the real stream** (`ReplicationLoop`), not the SQL interface
   (`pg_logical_slot_get_binary_changes`): same connection, same pinned session settings
   (ADR 0009), same header LSN semantics as production.
3. **Location:** samples and their reader live in `muninn-testkit`
   (`wal-samples/pg16/`), usable by `decoding` and `replication` tests without a module cycle.
   The capture test lives in `replication` and runs only with
   `-Dmuninn.walsamples.capture=true`. CI never regenerates samples.
4. **Raw bytes, no normalisation.** LSNs, xids, OIDs and timestamps change on every capture.
   Tests assert semantics (names, values, event kinds, image markers) and relations
   (`commit_lsn == final_lsn`), never absolute LSNs, xids or OIDs.
5. **One replication slot per scenario**, so every sample is self-contained: pgoutput sends a
   `Relation` only the first time a table appears in a walsender session.

## Consequences

- **Positive:** fast decoder tests on real bytes; samples double as readable protocol
  documentation; a PostgreSQL upgrade becomes a new `pgNN/` directory replayed by the same suite.
- **Negative:** regenerating produces large diffs; a sample reflects one server version and one
  set of settings.