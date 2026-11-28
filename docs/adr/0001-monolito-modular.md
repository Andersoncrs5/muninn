# ADR 0001: Modular monolith with hexagonal boundaries

- **Status:** Accepted
- **Date:** 2026-11-27
- **Phase:** 0

## Context

Muninn reads the PostgreSQL WAL through a logical replication slot, decodes `pgoutput`
messages, and applies them to projections in a separate database.

Two facts shape the architecture:

1. **A logical replication slot accepts one consumer at a time.** The read side cannot scale
   horizontally by running more instances against the same slot, regardless of how the code is
   deployed.
2. **The core of the project is pure logic** (binary decoding, transaction buffering, idempotent
   application rules) that must be tested exhaustively and quickly, independent of any framework.

The project also requires hexagonal ports (`ReplicationSourcePort`, `WalDecoderPort`,
`ProjectionSinkPort`, `OffsetStorePort`, `SnapshotPort`) and a hard rule that the offset and the
projection are written in the same transaction.

## Options

### Option A: Microservices (reader and applier as separate services)

A reader service decodes the WAL and publishes events to a broker; an applier service consumes
them and writes projections.

- **Pros:** independent scaling of the apply side; failure isolation.
- **Cons:** requires operating a broker from day one; adds a network hop and a second delivery
  guarantee to reason about; the read side still cannot scale; the offset-and-projection
  atomicity rule now spans two processes and a broker.

### Option B: Single Maven module, boundaries by package

One module, with packages per concern and ArchUnit tests guarding the rules.

- **Pros:** simplest build; no multi-module friction with Quarkus.
- **Cons:** boundaries are enforced only by tests, after the fact; the decoder cannot be compiled
  or tested without the whole Quarkus application on the classpath.

### Option C: Modular monolith, one Maven module per concern

One deployable, split into Maven modules. Ports live in `muninn-core`. The domain modules
(`core`, `decoding`, `projection`, `engine`) are plain Java; Quarkus appears only in adapters and
in `muninn-app`.

- **Pros:** boundaries enforced by the compiler (an undeclared dependency does not compile);
  domain tests run in milliseconds with plain JUnit; the `engine ↔ sink` boundary is an explicit
  seam that can later become a process boundary with a broker in between.
- **Cons:** more `pom.xml` files; Quarkus multi-module specifics (Jandex index for CDI beans in
  library modules, `install` before dev mode).

## Decision

**Option C: modular monolith with hexagonal boundaries.**

The slot's single-consumer constraint removes the main benefit of splitting into services, while
the cost of a broker and a cross-process atomicity rule would arrive immediately. Compiler-enforced
boundaries and a framework-free core give the strongest guarantees for the part of the project
that matters most: decoding and idempotent application.

## Consequences

- **Positive:**
  - The decoder, buffer and projection rules are testable without containers or Quarkus.
  - Module dependencies are visible in `pom.xml` and documented in `docs/architecture.md`.
  - Scaling the apply side (phase 6) and a future broker-based split require no rewrite of the
    domain modules.
- **Negative:**
  - Library modules with CDI beans need the Jandex Maven plugin; forgetting it makes beans
    silently invisible to Quarkus.
  - `make dev` runs `mvn install` before Quarkus dev mode.
- **Follow-ups:**
  - ArchUnit tests in `muninn-app` asserting that adapters do not depend on each other and that
    `muninn-engine` does not import `org.postgresql` or `io.quarkus` (phase 8).
  - Document the read-side scaling limit in `LIMITATIONS.md`.