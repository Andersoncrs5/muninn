# ADR 0009: Column values as raw text with on-demand typed conversion

- **Status:** Accepted
- **Date:** 2026-11-28
- **Phase:** 1

## Context

`pgoutput` (protocol version 1, text mode) sends every column value as text, produced by the
type's output function. The column type is known only as an OID, sent in the `Relation` message.
The question is where text becomes a typed Java value: in the decoder, in the consumers, or
somewhere in between.

Relevant facts:

- **Text depends on session settings.** The output of `timestamptz` depends on the replication
  session's `TimeZone`; dates depend on `DateStyle`; `bytea` on `bytea_output`. pgjdbc sends the
  JVM time zone at connection time, so the same row produces different bytes on a developer
  machine (UTC-3) and in CI (UTC).
- **Some valid PostgreSQL values have no natural Java representation:** `numeric` accepts `NaN`
  and `Infinity` (not representable in `BigDecimal`); `timestamptz` accepts `infinity`.
- **The phase 1 oracle (`test_decoding`) also produces text.**
- The domain uses a small set of types: `int8`, `text`, `numeric`, `timestamptz`. Phase 1 tests
  add `jsonb`, `bytea` and `uuid`.

## Options

### Option A: Raw text all the way

Events carry text plus the type OID; every consumer converts.

- **Pros:** the decoder is total; no information loss.
- **Cons:** conversion logic is duplicated across consumers; no type safety.

### Option B: The decoder converts every value by OID

Events carry `Long`, `BigDecimal`, `OffsetDateTime`, and so on.

- **Pros:** typed domain from the source.
- **Cons:** the decoder can fail because of data rather than protocol, stopping the stream without
  domain context; `NaN` and `infinity` are lost or rejected; comparing against the text-based
  oracle requires converting back.

### Option B': The decoder converts eagerly, keeping the raw text as a fallback

- **Pros:** the decoder never fails on data.
- **Cons:** converts columns that no projection reads; every consumer must check whether the
  conversion succeeded before using the value.

### Option C: Raw text in the event, typed conversion on demand

Events carry text plus the type OID. `muninn-core` provides a converter with a closed, explicit
set of supported types, called by projections when they need a value. Unsupported types and
unrepresentable values raise a specific exception at the call site.

- **Pros:** the decoder is total; tests compare text with text; conversion lives in one place;
  conversion errors surface in the projection, where table, key and LSN are known and the event
  can be routed to the dead-letter store.
- **Cons:** two concepts (raw value and typed access); conversion runs on each read.

Third-party codecs (pgjdbc types, r2dbc-postgresql, Vert.x PG client) were considered. They
address type coverage, which is not the problem: they could be used inside B or C equally, and
none of them removes the failure-location or representation issues. The JDK covers every type the
project needs.

## Decision

**Option C, with the replication session's output settings pinned.**

1. `ColumnValue` is a sealed type: `Null`, `UnchangedToast`, `Text(String raw, int typeOid)`.
2. `PgTypes` in `muninn-core` converts the supported OIDs using the JDK only: `int2`, `int4`,
   `int8`, `numeric`, `text`, `varchar`, `bool`, `uuid`, `timestamptz`, `timestamp`, `date`,
   `jsonb` (as `String`) and `bytea`.
3. Any other OID raises `UnsupportedTypeException`. `NaN`, `Infinity` and `infinity` raise
   `UnrepresentableValueException`. No value is ever silently converted to something else.
4. The replication connection runs, as its very first command:

   ```sql
   SET TimeZone = 'UTC';
   SET DateStyle = 'ISO, MDY';
   SET IntervalStyle = 'postgres';
   SET bytea_output = 'hex';
   SET extra_float_digits = 1;
   ```

   These must run before any slot command: once a slot is created with an exported snapshot,
   any further command on that connection invalidates the snapshot.

   The `options=-c TimeZone=UTC` connection property was rejected: pgjdbc also sends `TimeZone` in
   the startup packet, and PostgreSQL applies startup parameters after `options`, so the JVM time
   zone would silently win.

## Consequences

- **Positive:**
  - The same row produces the same bytes on any machine, which makes captured WAL samples
    portable and the phase 2 "byte-for-byte identical" test independent of the environment.
  - The decoder only fails on malformed protocol, never on data.
  - Adding a type is one case in `PgTypes` plus one test.
- **Negative:**
  - Projections call `asXxx()` explicitly; there is no automatic typed view of an event.
  - Repeated reads of the same value convert repeatedly. Negligible compared to I/O; to be
    confirmed by the phase 8 benchmarks if it ever becomes a question.
- **Follow-ups:**
  - Phase 5 maps `UnsupportedTypeException` and `UnrepresentableValueException` to the
    dead-letter policy (ADR 0006).