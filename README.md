# cdc

This project uses Quarkus, the Supersonic Subatomic Java Framework.

If you want to learn more about Quarkus, please visit its website: <https://quarkus.io/>.

## Running the application in dev mode

You can run your application in dev mode that enables live coding using:

```shell script
./mvnw quarkus:dev
```

> **_NOTE:_**  Quarkus now ships with a Dev UI, which is available in dev mode only at <http://localhost:8080/q/dev/>.

## Packaging and running the application

The application can be packaged using:

```shell script
./mvnw package
```

It produces the `quarkus-run.jar` file in the `target/quarkus-app/` directory.
Be aware that it’s not an _über-jar_ as the dependencies are copied into the `target/quarkus-app/lib/` directory.

The application is now runnable using `java -jar target/quarkus-app/quarkus-run.jar`.

If you want to build an _über-jar_, execute the following command:

```shell script
./mvnw package -Dquarkus.package.jar.type=uber-jar
```

The application, packaged as an _über-jar_, is now runnable using `java -jar target/*-runner.jar`.

## Creating a native executable

You can create a native executable using:

```shell script
./mvnw package -Dnative
```

Or, if you don't have GraalVM installed, you can run the native executable build in a container using:

```shell script
./mvnw package -Dnative -Dquarkus.native.container-build=true
```

You can then execute your native executable with: `./target/cdc-0.0.1-runner`

If you want to learn more about building native executables, please consult <https://quarkus.io/guides/maven-tooling>.

## Related Guides

- REST ([guide](https://quarkus.io/guides/rest)): Build RESTful web services and APIs using Jakarta REST (formerly JAX-RS)
- Flyway ([guide](https://quarkus.io/guides/flyway)): Handle your database schema migrations
- SmallRye Fault Tolerance ([guide](https://quarkus.io/guides/smallrye-fault-tolerance)): Build fault-tolerant network services
- Scheduler ([guide](https://quarkus.io/guides/scheduler)): Schedule recurring tasks and periodic jobs using cron expressions or fixed intervals
- Logging JSON ([guide](https://quarkus.io/guides/logging#json-logging)): Add JSON formatter for console logging
- SmallRye Health ([guide](https://quarkus.io/guides/smallrye-health)): Monitor service health
- Container Image Jib ([guide](https://quarkus.io/guides/container-image#jib)): Build container images of your application using Jib
- JDBC Driver - PostgreSQL ([guide](https://quarkus.io/guides/datasource)): Connect to the PostgreSQL database via JDBC
- Micrometer Registry Prometheus ([guide](https://quarkus.io/guides/telemetry-micrometer)): Enable Prometheus support for Micrometer
- Hibernate Validator ([guide](https://quarkus.io/guides/validation)): Bean validation using Hibernate Validator and Jakarta Validation annotations
- SmallRye OpenAPI ([guide](https://quarkus.io/guides/openapi-swaggerui)): Generate OpenAPI schemas and serve Swagger UI for REST API documentation
- REST Jackson ([guide](https://quarkus.io/guides/rest#json-serialisation)): Jackson serialization support for Quarkus REST. This extension is not compatible with the quarkus-resteasy extension, or any of the extensions that depend on it
- OpenTelemetry ([guide](https://quarkus.io/guides/opentelemetry)): Use OpenTelemetry to trace services
- Agroal - DB connection pool ([guide](https://quarkus.io/guides/datasource)): JDBC Datasources and connection pooling

## Provided Code

### REST

Easily start your REST Web Services

[Related guide section...](https://quarkus.io/guides/getting-started-reactive#reactive-jax-rs-resources)

### SmallRye Health

Monitor your application's health using SmallRye Health

[Related guide section...](https://quarkus.io/guides/smallrye-health)

## Phase 0 demo: raw bytes from the WAL

**Requirements:** Docker with Compose v2.17+, JDK 25.

```bash
make env     # creates .env from .env.example
make up      # source (wal_level=logical) + sink PostgreSQL
make check   # wal_level, publication, replicator role
make dev     # runs the app in Quarkus dev mode
```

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

The app logs one hexdump per `pgoutput` message: `B` (Begin), `R` (Relation, only the first
time the table appears in the session), `I` (Insert) and `C` (Commit):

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
  (`current - restart_lsn`). This is the number that fills the source disk if the connector
  stays down.

> In phase 0 the connector does not report LSN feedback yet, so the slot does not advance and
> every restart replays from the same position. This is resolved in phase 3.

The same flow is verified automatically by `Phase0AcceptanceIT`.