# Activity Service

A **reactive** read model of wallet activity, built in **Java 25 + Spring
WebFlux**. It consumes the events that [wallet-api](https://github.com/EmmanuelML78/wallet-api)
publishes to **Amazon EventBridge**, reads them from an **SQS** queue, stores them
in **DynamoDB**, and serves
each user their own activity feed, both as a list and **live over Server-Sent Events**.

![Java](https://img.shields.io/badge/Java-25_LTS-orange)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.2_WebFlux-6DB33F)
![AWS](https://img.shields.io/badge/AWS-EventBridge_%2B_SQS_%2B_DynamoDB-FF9900)
![License](https://img.shields.io/badge/license-MIT-blue)

**Highlights**

- Non-blocking from end to end: Netty, Reactor, and the AWS SDK's async SQS client.
- At-least-once consumption made safe: entries have ids derived from the event, and a DynamoDB conditional write drops redeliveries atomically.
- DynamoDB table designed for its one access pattern: a user's feed, newest first, in a single `Query`.
- A message is deleted only after it is recorded; failures go back to the queue and end in a dead-letter queue.
- Users only ever see their own activity: the owner comes from the JWT, never from the URL.
- Each message is processed in a span that continues wallet-api's trace, so one OpenTelemetry trace covers both services.
- Prometheus metrics count messages by outcome (processed, ignored, failed) and time them, on a management port clients never reach.
- Hexagonal architecture enforced by ArchUnit, tested against SQS on LocalStack.

---

## How it fits

```mermaid
flowchart LR
    subgraph WA["wallet-api"]
        UC["Deposit / transfer<br/>use case"] --> OB[(outbox_events)]
        OB --> RL["Outbox relay"]
    end
    RL -- PutEvents --> EB[[EventBridge bus<br/>wallet-events]]
    EB -- "rule: source = wallet-api" --> Q[[SQS queue<br/>wallet-activity]]
    Q -- "long polling" --> AS
    subgraph AS["activity-service"]
        L["SQS listener"] --> R["Record activity"] --> M[(DynamoDB<br/>wallet-activity)]
        R --> F["Live feed"]
    end
    U(("User")) -- "GET /api/activity<br/>GET /api/activity/stream (SSE)" --> AS
```

The two services share **no code and no database**. They agree only on the JSON
of the events and on the JWT that wallet-api issues.

## Quick path

You need **JDK 25** and **Docker**. Run wallet-api with its event pipeline first
(from the wallet-api folder):

```bash
docker compose --profile aws up -d            # PostgreSQL + LocalStack (EventBridge, SQS, DynamoDB)
OUTBOX_RELAY_ENABLED=true AWS_ENDPOINT_URL=http://localhost:4566 AWS_REGION=us-east-1 \
  AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Then this service. The `local` profile points at that LocalStack, creates the
DynamoDB table if it is missing, and verifies tokens with the public key that the
running wallet-api publishes at `http://localhost:8080/.well-known/jwks.json`:

```bash
AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Get a token from wallet-api (`POST /api/auth/token`), make a deposit or a transfer there, then:

```bash
curl -H "Authorization: Bearer $TOKEN" localhost:8081/api/activity          # latest entries
curl -N -H "Authorization: Bearer $TOKEN" localhost:8081/api/activity/stream # live, keep it open
```

To see one trace across both services in Jaeger (http://localhost:16686), start
wallet-api's compose with `--profile observability` too, and run both services
with the `tracing` profile added: `-Dspring-boot.run.profiles=local,tracing`. The
same compose profile starts Prometheus (http://localhost:9090), which scrapes this
service's management port, 8091.

Docs: **http://localhost:8081/swagger-ui.html**. All tests: `./mvnw verify` (needs Docker).
On Windows use `mvnw.cmd`.

To run it on Kubernetes next to wallet-api, see [k8s/README.md](k8s/README.md).

## API

| Endpoint | Returns |
|----------|---------|
| `GET /api/activity?limit=20` | The caller's latest entries, newest first (`limit` 1–100) |
| `GET /api/activity/stream` | `text/event-stream`: one `activity` event per new entry, plus heartbeat comments |

Each entry:

```json
{
  "id": "1f63cc59-...:received",
  "type": "TRANSFER_RECEIVED",
  "walletId": "667bdad6-...",
  "amount": 12500.75,
  "currency": "COP",
  "counterpartyWalletId": "13bab970-...",
  "referenceId": "8407af79-...",
  "occurredAt": "2026-12-01T19:13:49.145959300Z"
}
```

`type` is `DEPOSIT`, `TRANSFER_SENT` or `TRANSFER_RECEIVED`. A transfer produces
one entry for the sender and one for the receiver. Errors use
[RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457); a missing or
invalid token gets `401`.

---

## Architecture

Same layout as wallet-api: hexagonal, organized by feature.

```
src/main/java/io/github/emmanuelml78/activityservice
├── activity/                  ← feature: activity feeds
│   ├── domain/                  ActivityEntry, WalletEvent (MoneyDeposited, MoneyTransferred)
│   ├── application/
│   │   ├── port/in/             RecordActivityUseCase, ActivityQueries
│   │   ├── port/out/            ActivityRepository, ActivityFeed
│   │   └── service/             use case implementations
│   └── infrastructure/
│       ├── messaging/           SQS listener + EventBridge envelope parser
│       ├── persistence/         DynamoDB read model (table layout, adapter)
│       ├── stream/              live feed (Reactor sink)
│       ├── web/                 REST + SSE controller
│       └── config/              wiring
└── shared/                    ← JWT validation, OpenAPI
```

## Decisions and trade-offs

**Why reactive here, and not in wallet-api.** This service mostly *waits*: on
SQS long polling and on open SSE connections that may sit idle for minutes.
With WebFlux a few event-loop threads hold thousands of those connections. wallet-api
is the opposite: short transactional requests on JDBC/JPA, which are blocking,
so Spring MVC with virtual threads is the simpler and equally scalable choice.
Picking the model per workload is the point.

**Reactor types in the application layer.** Use cases return `Mono`/`Flux`. That
is a dependency on Reactor, a library, but not on Spring or AWS (ArchUnit checks
both). In a reactive core, `Mono` is how you say "asynchronous result"; wrapping
it in a home-made type would add code without removing the dependency. The domain
itself stays plain Java with no Reactor.

**At-least-once in, exactly-once effect.** EventBridge, SQS and wallet-api's
outbox can all deliver an event more than once. Each activity entry gets an id
derived from the event id (`<eventId>`, or `<eventId>:sent` / `:received`), and
the repository stores it only if absent, atomically. A duplicate is recognised,
not stored, and not pushed to live streams.

**Delete after processing, never before.** The listener deletes a message only
after its entries are recorded. If processing fails, the message becomes visible
again after the visibility timeout and is retried; a queue redrive policy
(configured on the queue) moves it to a dead-letter queue after a few attempts.
Unknown event types are deleted and ignored, so wallet-api can add events without
breaking this consumer. Known types with missing fields fail and end in the DLQ.

**Our own model of their contract.** The events are parsed into this service's
own `MoneyDeposited` / `MoneyTransferred` records, not a shared library. Sharing
classes would couple the release cycles of both services; agreeing on the JSON
does not.

**The owner comes from the token.** There is no user or wallet id in the URL, so
there is nothing to tamper with: the feed belongs to the JWT subject. That is why
wallet-api's events carry `ownerId` / `sourceOwnerId` / `targetOwnerId`.

**One trace across services, carried by the event.** wallet-api stores the
request's W3C `traceparent` in each event. The listener extracts it and processes
the message in a `CONSUMER` span that is a child of that request, so Jaeger shows
the deposit and the entry it produced here as one trace. An event without
`traceparent` starts a new trace; tracing never blocks a message. A failure is
recorded on the span and its trace id is logged, so a message stuck in the DLQ
can be traced back to the request that caused it.

**One observation, a span and a metric.** The message is processed inside a
Micrometer `Observation` rather than a hand-made span. The tracing handler turns it
into that consumer span, and the metrics handler into the timer
`wallet_event_process_seconds`, tagged with `outcome` (`processed`, `ignored`,
`failed`) and `error`. One piece of code, two views: the trace explains *one*
message, the metric shows *all* of them, for example the failure rate
`sum(rate(wallet_event_process_seconds_count{outcome="failed"}[5m]))`.
Metrics are served on a separate **management port (8091)**, with the health
probes, so they are reachable inside the cluster but never by clients. The
OpenTelemetry starter would also push metrics over OTLP; that is turned off,
because Prometheus pulls them. Queue depth and age of the oldest message are
CloudWatch metrics of the SQS queue itself, so the service does not duplicate them.

**It verifies tokens, and cannot create them.** wallet-api signs with an RSA
private key (RS256) and publishes the public half as a JWKS. This service only
knows that URL. A shared HMAC secret would let any verifier mint tokens too, so a
leak here would compromise wallet-api; with a public key there is nothing here
worth stealing.
- The JWKS is fetched on first use and cached.
- A token with an unknown key id triggers a refetch, so a key rotated on
  wallet-api is picked up without restarting this service.
- Only RS256 is accepted.

**DynamoDB, designed from the access pattern.** The only question the service
asks is "this user's latest activity", so the table is built for exactly that:

| Key | Value | Why |
|-----|-------|-----|
| Partition key `ownerId` | the user id | a user's whole feed is one `Query`, never a `Scan` |
| Sort key `sortKey` | `2026-12-01T19:13:49.145959300Z#<entryId>` | items stay sorted by time; `ScanIndexForward=false` returns newest first; the id breaks ties |

Two details matter. The timestamp in the sort key has a **fixed width** (nine
fractional digits): `Instant.toString()` drops trailing zeros, and as text
`10:00:00.5Z` sorts *before* `10:00:00Z`. A test pins this. And amounts are
stored as **strings**: DynamoDB numbers drop trailing zeros (`250.50` would come
back as `250.5`).

Deduplication is a `PutItem` with `attribute_not_exists`: a redelivered event
produces the same key, and DynamoDB rejects it atomically even when two consumers
race. The repository was in memory in the first version; swapping it touched
only the adapter and the wiring, not the use cases. Because the read model is
derived from events, a new store can be filled by replaying them. In AWS the table
belongs to infrastructure code; the service only creates it when
`ACTIVITY_CREATE_TABLE=true` (local runs and tests).

**Live feed is per instance.** The SSE stream only sees events consumed by the
instance the user is connected to. With several replicas on one queue, a user
on replica A misses events that replica B consumed. A shared fan-out (an SNS topic
with a queue per replica, or Redis pub/sub) would fix it. Slow SSE clients get
best-effort delivery: they miss entries instead of slowing everyone down, and a
heartbeat comment every 15 s keeps proxies from closing idle connections.

**LocalStack pinned to 4.14.0.** Newer images require an account token since
March 2026; 4.14.0 is the last one that runs without it. It is only used in tests
and local runs.

---

## Testing

| Level        | What                                                         | Tools                     |
|--------------|--------------------------------------------------------------|---------------------------|
| Domain       | Events become the right entries; ids derived from the event  | JUnit 5, AssertJ          |
| Use cases    | Idempotent recording, newest-first queries, per-user isolation | Reactor `StepVerifier`, in-memory ports |
| Parsing      | EventBridge envelope, unknown types ignored, malformed rejected | JUnit 5                |
| Architecture | Domain is plain Java; application is free of Spring/AWS/Jackson | ArchUnit               |
| DynamoDB     | Round trip, conditional-write dedupe under concurrency, newest-first order, fixed-width sort key | Testcontainers LocalStack |
| Integration  | SQS → DynamoDB → feed, duplicates, messages deleted, SSE, JWT checks against a JWKS (unknown key, wrong issuer, old HS256 token rejected), validation, trace continued from the event, metrics by outcome on the management port only | Testcontainers LocalStack, WebTestClient, in-memory span exporter |

```bash
./mvnw test     # fast: unit + architecture tests (no Docker)
./mvnw verify   # everything, including *IT integration tests (needs Docker)
```

## Configuration

| Variable             | Default        | Notes |
|----------------------|----------------|-------|
| `JWT_JWK_SET_URI`    | none (required) | wallet-api's public keys, e.g. `http://wallet-api:8080/.well-known/jwks.json` |
| `JWT_ISSUER`         | `wallet-api`   | Expected `iss` claim |
| `ACTIVITY_QUEUE_URL` | none (required) | SQS queue subscribed to wallet-api's bus |
| `ACTIVITY_TABLE_NAME` | `wallet-activity` | DynamoDB table of the read model |
| `ACTIVITY_CREATE_TABLE` | `false` | Create the table at startup; local runs and tests only |
| `AWS_REGION`, `AWS_ENDPOINT_URL` | SDK defaults | Set the endpoint only for an emulator such as LocalStack |
| `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` | none (no export) | OTLP collector for traces, e.g. `http://jaeger:4318/v1/traces` |
| `MANAGEMENT_PORT` | `8091` | Actuator: health probes and `/actuator/prometheus`. Must differ from the server port, or metrics become public |

AWS credentials come from the SDK's default chain (environment, profile, or an
IAM role); they are never part of the application config. Health probes:
`/actuator/health/liveness` and `/actuator/health/readiness`, on the management port (8091).

## Tech stack

Java 25 · Spring Boot 4.2 (WebFlux, Security, Validation, Actuator) · Project
Reactor · AWS SDK v2 (async SQS and DynamoDB) · OpenTelemetry (Micrometer Tracing, OTLP) · Micrometer + Prometheus · springdoc-openapi · JUnit 5 · AssertJ ·
ArchUnit · Awaitility · Testcontainers (LocalStack) · Docker · Kubernetes · GitHub Actions

## License

[MIT](LICENSE)
