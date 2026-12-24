# Tomato Live — Architecture

Order dispatch and live tracking backend for a food-delivery platform operating at city scale (50,000 orders/day). When food is ready, the system assigns the nearest available rider within seconds, guarantees that no order is ever assigned to two riders, respects rider carrying capacity, and shows customers the rider moving live with an updated ETA.

This document describes the system architecture, data model, core flows, and the key design decisions (with tradeoffs) behind them.

---

## 1. Overview

| Aspect                       | Detail                                                                                      |
|------------------------------|---------------------------------------------------------------------------------------------|
| **Style**                    | Modular monolith — one deployable Spring Boot application, organised into clear modules     |
| **Language / Framework**     | Java 21, Spring Boot 3                                                                      |
| **Database**                 | PostgreSQL with PostGIS (spatial queries for nearest-rider matching)                        |
| **Realtime**                 | Server-Sent Events (SSE) for per-order tracking                                             |
| **Auth**                     | Stateless JWT, role-based (CUSTOMER, RESTAURANT, RIDER, ADMIN)                              |
| **Deployment**               | Docker Compose (app + PostgreSQL/PostGIS)                                                   |
| **Docs**                     | OpenAPI UI at `/docs`                                                                       |

### Goals

1. Assign a READY order to the nearest free rider in seconds, asynchronously (never inside the HTTP request).
2. Guarantee **zero double assignment** under parallel rider accepts, and never exceed a rider's capacity.
3. Ingest high-frequency rider location pings (every ~5 seconds) efficiently.
4. Give the customer live rider location, order status, and ETA in realtime.
5. Accept orders only after a verified, idempotent payment webhook.
6. Answer support questions ("where is my order?", "why is it late?") strictly from real order data via tool calls — never invent a status.

---

## 2. System architecture

```mermaid
flowchart TB
    Title["Tomato Live - Order Dispatch and Live Tracking"]

    subgraph Actors["Actors"]
        CU[Customer]
        RE[Restaurant]
        RI[Rider]
        AD[Admin]
        PP[Mock Payment Provider]
        SY["System: Dispatch Worker + Expiry Scheduler"]
    end

    subgraph Core["Core Domain and Services"]
        OS[OrderService]
        PS[PaymentService]
        DW[DispatchWorker]
        OF[OfferService]
        TS["TrackingService - SSE"]
        SS["SupportService - tool calls"]
        DB[(PostgreSQL + PostGIS)]
    end

    subgraph Strategies["Matching Strategies - Strategy Pattern"]
        RMS[RiderMatchingStrategy]
        NE[NearestRiderStrategy]
        HR[HighestRatedStrategy]
    end

    CU -->|"placeOrder - Idempotency-Key"| OS
    PP -->|"payment.succeeded webhook - signed"| PS
    RE -->|"acceptOrder / markReady"| OS
    SY -->|"poll READY unassigned orders"| DW
    DW -->|"findMatchingRider"| RMS
    RMS -.-> NE
    RMS -.-> HR
    DW -->|"createOffer - 30s expiry"| OF
    RI -->|"getOffers / acceptOffer"| OF
    RI -->|"updateLocation - every 5s"| TS
    RI -->|"pickUp / deliverOrder"| OS
    OS --> DB
    PS --> DB
    DW --> DB
    OF --> DB
    TS --> DB
    SS --> DB
    CU -->|"trackOrder - SSE"| TS
    CU -->|"askSupport"| SS
    AD -->|"cancelOrder in READY"| OS

    subgraph Prod["Production Checklist"]
        PC["Swagger / OpenAPI, DEV-PROD profiles, Integration tests, Bounded async executor, Pessimistic-lock accept, Idempotent webhooks"]
    end
```

The database row itself is the dispatch queue: an order in state `READY` with no assigned rider is dispatch work. The HTTP request that marks an order READY only enqueues it; assignment happens in the worker.

### How each requirement is satisfied

| Requirement                          | Satisfied by                                                              | Key guarantee                                                                                                                                                                |
|--------------------------------------|---------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **M1 Auth and roles**                | Stateless JWT + method-level security (`@Secured` / `@PreAuthorize`)      | One consistent error envelope for every success and failure; BCrypt password hashing                                                                                         |
| **M2 State machine + idempotency**   | `OrderService` transition guard + `Idempotency-Key` lookup on create      | Only legal transitions (`PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED`, defined cancellation rules); a repeated key returns the original order, never a duplicate   |
| **M3 Rider locations**               | Latest PostGIS `Point` per rider + `lastLocationAt` check                 | One indexed row update per ping; riders silent for 60 seconds are treated as offline by dispatch                                                                             |
| **M4 Dispatch under concurrency**    | Async worker + sequential offers (30s expiry) + pessimistic-lock accept   | Nearest available rider within capacity gets exactly one active offer; parallel accepts produce exactly one winner and clean `409` for the rest                              |
| **M5 Live tracking + ETA**           | SSE stream per order (`TrackingService`)                                  | Status, rider location, and ETA are pushed on every change; ETA is always computable from latest ping to delivery point                                                      |
| **M6 Payments**                      | Signed webhook verification + `ProcessedEvent` idempotency store          | Forged, stale, or replayed webhooks are rejected or safely acknowledged; restaurant acceptance is blocked until payment succeeds                                             |
| **M7 AI support**                    | Tool calls over real order data (`SupportService`)                        | Answers cite only stored status, location, and timestamps; unknown orders are reported as unknown, never invented; delay reasons are classified for ops                      |
| **G1 Integration tests**             | Race and contract tests against real PostgreSQL/PostGIS                   | Parallel-accept, illegal-transition, forged-webhook, and replay scenarios are executable tests, not manual claims                                                            |
| **G2 Simulator**                     | Seeding/simulator script (200 orders, 100 moving riders)                  | Dispatch and tracking are exercised at evaluation scale before submission                                                                                                    |

### Module structure

| Module                         | Responsibility                                                                       |
|--------------------------------|--------------------------------------------------------------------------------------|
| `controllers/`                 | HTTP layer only — DTOs in/out, status codes. No business logic.                      |
| `services/` (+ `impl/`)        | Business logic behind interfaces.                                                    |
| `repositories/`                | All database access (`JpaRepository`).                                               |
| `entities/` (+ `enums/`)       | Persistence model. Enums stored as strings.                                          |
| `dto/`                         | Request/response shapes. Controllers and services speak DTOs, never entities.        |
| `strategies/`                  | Rider-matching and fare strategies, selected at runtime by a strategy manager.       |
| `dispatch/`                    | Async dispatch worker and offer-expiry scheduler.                                    |
| `tracking/`                    | SSE emitters per order; publishes status/location/ETA events.                        |
| `payments/`                    | Webhook signature verification and idempotent processing.                            |
| `support/`                     | Support tools over real order data.                                                  |
| `security/`                    | `JwtService`, JWT filter, security configuration, password hashing.                  |
| `configs/`                     | Mapper, async executor, OpenAPI configuration.                                       |
| `advices/`                     | Uniform API response wrapper and global exception handling.                          |
| `exceptions/`                  | Domain exceptions mapped to consistent error responses.                              |

Response discipline: every endpoint returns the same envelope — `{ "timestamp": ..., "data": ..., "error": ... }` — and every error uses one consistent format (`code`, `message`, field sub-errors for validation).

---

## 3. Data model (UML)

```mermaid
erDiagram
    User {
        Long id PK
        List_Role roles
        String name
        String email
        String passwordHash
    }

    Customer {
        Long id PK
        User user FK
        Double rating
    }

    Restaurant {
        Long id PK
        User user FK
        String name
        Location location
        Boolean open
        Double rating
    }

    Rider {
        Long id PK
        User user FK
        Location currentLocation
        Instant lastLocationAt
        Int capacity
        Boolean available
        Double rating
    }

    Order {
        Long id PK
        Customer customer FK
        Restaurant restaurant FK
        OrderStatus status
        PaymentStatus paymentStatus
        Location deliveryLocation
        BigDecimal total
        String idempotencyKey
        LocalDateTime createdAt
    }

    OrderItem {
        Long id PK
        Order order FK
        String name
        Int quantity
        BigDecimal price
    }

    Offer {
        Long id PK
        Order order FK
        Rider rider FK
        OfferStatus status
        LocalDateTime expiresAt
    }

    Payment {
        Long id PK
        Order order FK
        BigDecimal amount
        PaymentStatus status
        String providerRef
    }

    ProcessedEvent {
        String eventId PK
        String type
        LocalDateTime processedAt
    }

    User ||--|| Customer : "1:1 role profile"
    User ||--|| Restaurant : "1:1 owned profile"
    User ||--|| Rider : "1:1 role profile"
    Customer ||--o{ Order : "1:N places orders"
    Restaurant ||--o{ Order : "1:N receives orders"
    Order ||--o{ OrderItem : "1:N contains items"
    Rider ||--o{ Order : "1:N assigned orders"
    Order ||--o{ Offer : "1:N offers over time"
    Rider ||--o{ Offer : "1:N offers received"
    Order ||--|| Payment : "1:1 paid by"
    Payment ||--o{ ProcessedEvent : "1:N webhook events"
```

### Actor-wise operations blueprint

| Actor                | Planned operations                                                                                             | Key rule                                                                                                 |
|----------------------|----------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------------------------|
| **Customer**         | `signUp`, `logIn`, `placeOrder`, `cancelOrder`, `trackOrder`, `askSupport`                                     | Order creation is idempotent (`Idempotency-Key`); can cancel only in `PLACED` / `ACCEPTED`               |
| **Restaurant**       | `signUp`, `logIn`, `acceptOrder`, `markReady`, `cancelOrder`                                                   | Only its own orders; `ACCEPTED` only after payment succeeds                                              |
| **Rider**            | `signUp`, `logIn`, `updateLocation` (system, every ~5s), `getOffers`, `acceptOffer`, `pickUp`, `deliver`       | Accept only own unexpired offers; pick up/deliver only orders assigned to it; never above capacity       |
| **Admin**            | `onboardRestaurant`, `onboardRider`, `cancelOrder`                                                             | Only admin may cancel an order already in `READY` (assigned rider is freed)                              |
| **System**           | `dispatchWorker` (polls READY orders), `offerExpiry` (30s), `updateLocation` handling                          | Assignment never happens inside an HTTP request                                                          |

### Model notes

- `User` is the login identity; a user can hold several roles. `Customer`, `Restaurant`, and `Rider` are 1:1 profiles of a user.
- A rider's location is the **latest PostGIS `Point` on the rider row** (SRID 4326), overwritten on every ping — no per-ping history rows. This keeps the write path to a single indexed row update and is all that dispatch and tracking need.
- `Offer` is a separate entity because expiry/timeout lives on it. An order's `assignedRider` is set only when an offer is accepted; there is at most one active (`PENDING`) offer per order.
- `ProcessedEvent.eventId` is unique and is the payment webhook's idempotency key.
- Location columns use `Geometry(Point, 4326)` (WGS-84 GPS coordinates).

---

## 4. Core flows

### 4.1 Placing an order (idempotent)

1. Customer sends `POST /api/orders` with an `Idempotency-Key` header.
2. If that key was already used by this customer, the existing order is returned — no duplicate is created, even on retries/double-clicks.
3. Otherwise, a new order is created in state `PLACED` with payment `PENDING`, items and total stored atomically in one transaction.

### 4.2 Payment webhook (before acceptance)

1. The provider sends `POST /api/payments/webhook` with header `X-Signature: t=<unix>,v1=<hex HMAC-SHA256(secret, "t.rawBody")>`.
2. The signature is recomputed over the **raw** body and compared in constant time; the timestamp must be fresh. Forged or stale signatures are rejected.
3. The `eventId` is checked against `ProcessedEvent`: an already-processed event is acknowledged without re-processing (replay-safe).
4. Only then is the payment marked `SUCCEEDED`. A restaurant can move an order to `ACCEPTED` only after payment has succeeded.
5. Amount mismatches are rejected.

### 4.3 Dispatch (async, sequential offers)

```mermaid
sequenceDiagram
    participant R as Restaurant
    participant W as Dispatch Worker
    participant DB as Database (PostGIS)
    participant D as Rider
    R->>DB: order READY
    W->>DB: poll READY + unassigned orders
    W->>DB: nearest available rider (ST_DWithin, capacity + online checks)
    W->>DB: create Offer (PENDING, expires in 30s)
    D->>DB: accept offer
    DB-->>D: assigned (or 409 if already taken / expired)
    Note over W: no accept in 30s -> offer EXPIRED -> next rider
```

1. When an order becomes `READY`, nothing is assigned in the HTTP request. The order simply becomes dispatch work in the database.
2. A `@Scheduled` polling worker hands execution to a bounded `@Async` executor (custom `ThreadPoolTaskExecutor`; the default unlimited-thread executor is deliberately avoided).
3. For each unassigned READY order, the worker finds the nearest **available and online** rider who still has capacity and has not already been offered this order, using a PostGIS query (`ST_DWithin` radius filter on the spatial index, then distance ordering, `LIMIT 1`).
4. It creates exactly one active `Offer` per order with a 30-second expiry. The rider discovers it via `GET /api/riders/:id/offers`.
5. If nobody accepts within 30 seconds, the expiry scheduler marks the offer `EXPIRED` and the worker offers the order to the next nearest rider. If no rider is reachable, the order stays `READY` and the worker retries periodically.
6. On accept, the rider picks up (`PICKED_UP`) and finally delivers (`DELIVERED`), which frees one capacity slot.

Online definition: a rider whose last location ping is younger than 60 seconds. Silent riders are treated as offline by dispatch regardless of their `available` flag.

### 4.4 Preventing double assignment (the core concurrency problem)

Two riders can accept the same offer at the same instant. A naive check-then-act ("is it free? then assign") loses this race. The accept path is therefore:

1. `@Transactional` accept method.
2. Load the order and the rider with `@Lock(PESSIMISTIC_WRITE)` — the first transaction takes the row locks; concurrent accepts **wait** instead of both proceeding.
3. Inside the lock, re-check everything: offer still `PENDING` and unexpired, order still unassigned, rider still available and under capacity.
4. Assign, mark the offer `ACCEPTED`, increment the rider's active count, commit.
5. The waiting transaction now reads an already-assigned order and fails cleanly with `409 Conflict`.

The lock is row-scoped and the transaction is deliberately short — no external calls (notifications, payment calls) happen inside it, so connection-pool threads are never held across slow I/O.

Capacity is enforced inside the same transaction: a rider's active (assigned, not yet delivered) orders must be below capacity, checked on the locked rider row as well, so parallel accepts by one rider cannot overshoot capacity either.

### 4.5 Order state machine

```mermaid
stateDiagram-v2
    [*] --> PLACED: order created<br/>payment PENDING
    PLACED --> ACCEPTED: restaurant accepts<br/>payment must be SUCCEEDED
    PLACED --> CANCELLED: customer or restaurant cancels
    ACCEPTED --> READY: restaurant marks ready<br/>dispatch enqueued
    ACCEPTED --> CANCELLED: customer or restaurant cancels
    READY --> PICKED_UP: assigned rider picks up
    READY --> CANCELLED: admin cancels, rider freed
    PICKED_UP --> DELIVERED: assigned rider delivers, capacity freed
    DELIVERED --> [*]
    CANCELLED --> [*]
```

Only legal transitions are allowed; anything else is rejected and the state is unchanged. Cancellation rules: customer/restaurant may cancel in `PLACED`/`ACCEPTED`; in `READY` only an admin may cancel (the assigned rider is freed); after `PICKED_UP` an order can no longer be cancelled.

Role rules on transitions: restaurant-only for `ACCEPTED`/`READY` on its own orders, assigned-rider-only for `PICKED_UP`/`DELIVERED`, admin may do everything.

### 4.6 Rider location ingestion and live tracking

- `POST /api/riders/:id/location` accepts a ping (lat/lng), validates ranges, and overwrites the rider's latest `Point` plus `lastLocationAt`. One indexed row update per ping — no history table to bloat at 5-second intervals from thousands of riders.
- `GET /api/orders/:id/track` is an SSE stream. On subscribe it immediately sends the current snapshot, then pushes an event on every relevant change (status change, assignment, location ping):

```json
{
  "order_id": "…",
  "status": "PICKED_UP",
  "rider_location": { "lat": 28.6139, "lng": 77.2090 },
  "eta_minutes": 6,
  "timestamp": "2026-12-24T10:15:00Z"
}
```

- ETA is computed from straight-line distance (haversine) between the rider's latest location and the delivery location at a typical city riding speed. It is always computable without any external dependency, and updates on every ping.
- SSE was chosen over WebSocket deliberately: this channel is one-directional (server → customer), which is exactly what SSE is for, with far less connection/state machinery.

### 4.7 AI support (grounded, tool-based)

`POST /api/support/ask` answers "where is my order?" and "why is it late?" by calling internal tools over real data — `getOrderStatus`, `getRiderLocation`, `getEta`, `classifyDelay` — and composing the answer only from their results:

- If the order does not exist (or does not belong to the caller), it says so. It never invents a status, location, or ETA.
- Delay classification is rule-based over real timestamps and state: payment pending, restaurant preparing, awaiting rider assignment, rider offline (no ping for 60s+), rider en route, delivered, etc. The same classification is exposed for ops.
- Tool identity is taken from the authenticated principal, never from model-supplied arguments.

---

## 5. Security

- Stateless JWT (HS256): short-lived access tokens carrying `sub` (user id) and roles; passwords stored as BCrypt hashes. Secrets come from environment variables, never from committed properties.
- A JWT authentication filter runs before the authorization filter and populates the security context on every request; filter-layer auth failures are bridged into the same consistent JSON error format (`401`/`403`) as the rest of the API instead of leaking stack traces or HTML error pages.
- Method-level authorization (`@Secured` / `@PreAuthorize`) encodes the role and ownership rules of section 4.5, e.g. a restaurant can only transition its own orders, a rider can only report its own location and accept its own offers.
- Input validation (Bean Validation on DTOs, `@Valid` at the controller boundary) plus one global exception handler give a single, predictable error contract.
- The payment webhook is authenticated by HMAC signature (section 4.2), not by JWT.
- Test/eval actor creation (`POST /api/eval/actors`) exists only when an environment flag enables it on a deployment; it is off by default.

---

## 6. Key design decisions and tradeoffs

| Decision                      | Chosen                                                                     | Alternative rejected                                                     | Why                                                                                                                                                                                                              |
|-------------------------------|----------------------------------------------------------------------------|--------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| System shape                  | Modular monolith, one deployable                                           | Microservices (discovery, gateway, config server)                        | Solo entry, Build level. One live link to keep healthy; modules can be extracted later.                                                                                                                          |
| Nearest-rider search          | PostGIS `ST_DWithin` + distance ordering                                   | Redis GEO                                                                | PostGIS is already the system of record; the spatial index makes the radius query `O(log N)`. One datastore to operate.                                                                                          |
| Location storage              | Latest point only, overwritten per ping                                    | Per-ping history table                                                   | At 5s pings a history table grows unboundedly and serves no requirement here.                                                                                                                                    |
| Double-assignment guard       | Pessimistic row lock (`@Lock(PESSIMISTIC_WRITE)`) + in-lock rechecks       | Check-then-act under `@Transactional` alone; optimistic `@Version`       | Conflicts here are frequent (parallel accepts are the tested scenario), so waiting on a lock beats failing-and-retrying. `@Version` remains the right tool for rare-conflict edits (e.g. profile updates).       |
| Offer model                   | Sequential: one rider, 30s expiry, then next                               | Broadcast to N riders, first accept wins                                 | The brief requires timeout-and-move-on semantics, which broadcast cannot express cleanly.                                                                                                                        |
| Dispatch queue                | Database queue + `@Scheduled` polling + bounded `@Async` executor          | Kafka / external broker                                                  | No extra infrastructure to deploy or keep alive; polling with a bounded executor is sufficient and observable in one place.                                                                                      |
| Async executor                | Custom bounded `ThreadPoolTaskExecutor`                                    | Default `@Async` executor                                                | The Spring default creates an unbounded number of threads — a memory-exhaustion trap under load.                                                                                                                 |
| Realtime                      | SSE                                                                        | WebSocket                                                                | One-directional server → customer stream; SSE gives reconnect and plain-HTTP simplicity for free.                                                                                                                |
| ETA                           | Haversine distance ÷ city speed, always available                          | External routing API only                                                | ETA must never depend on a third-party call succeeding during evaluation; a routing provider can later refine the number.                                                                                        |
| Payments                      | External provider + signed, idempotent webhook                             | Internal wallet ledger                                                   | The provider is the source of truth for payment state; the webhook is its contract.                                                                                                                              |
| Authorization                 | Built-in method security                                                   | Custom AOP aspects per method                                            | Built-ins are explicit and auditable; AOP is reserved for cross-cutting logging/timing.                                                                                                                          |
| Fetching                      | `LAZY` associations + DTO projections                                      | Eager fetching / returning entities                                      | Avoids N+1 query explosions and serialization of persistence internals.                                                                                                                                          |

### Scaling notes

- **Location writes:** one row update per ping on an indexed table; riders are the only writers and each writes only its own row, so contention is negligible. Sharding by city/geohash and a Redis GEO cache are the natural next steps if a single Postgres ever saturates.
- **Dispatch:** the worker claims READY orders from the database queue; workers can be scaled horizontally with `SELECT ... FOR UPDATE SKIP LOCKED`-style claiming so two workers never take the same order.
- **Stateless app tier:** JWT auth and no server-side sessions mean app instances can be added freely; SSE connections are the only per-instance state and are bounded by connection limits.
- **Offer expiry** is handled by an in-process scheduler; in a multi-instance deployment this scheduler must be leader-elected or acceptably idempotent (expiring an already-expired offer is a no-op by design).

---

## 7. API summary

| Endpoint                                            | Purpose                                                         |
|-----------------------------------------------------|-----------------------------------------------------------------|
| `POST /api/auth/signup`                             | Register a user (BCrypt-hashed password, role assigned)         |
| `POST /api/auth/login`                              | Log in and receive a JWT access token                           |
| `POST /api/orders`                                  | Create order (requires `Idempotency-Key`)                       |
| `POST /api/orders/:id/status`                       | Transition order status (role/state rules apply)                |
| `GET /api/orders/:id`                               | Order detail — includes `id`, `status`, `total`                 |
| `GET /api/orders/:id/track`                         | SSE stream: status, rider location, ETA                         |
| `POST /api/riders/:id/location`                     | Rider location ping                                             |
| `GET /api/riders/:id/offers`                        | Pending offers for a rider                                      |
| `POST /api/riders/:id/offers/:offerId/accept`       | Accept an offer (race-safe)                                     |
| `POST /api/payments/webhook`                        | Signed payment webhook (idempotent)                             |
| `POST /api/support/ask`                             | Grounded support answers from order tools                       |
| `POST /api/eval/actors`                             | Create test riders/restaurants/customers (env-flag gated)       |
| `/docs`                                             | OpenAPI / Swagger UI                                            |

Order JSON always includes at least `id`, `status`, and `total`.

### Evaluation test hooks (exact contract)

These endpoints and shapes are implemented exactly as the evaluation harness expects:

- **Create actors:** `POST /api/eval/actors` (only when `ENABLE_EVAL_ACTORS=true`) with `{ "riders": n, "restaurants": n, "customers": n, "near": { "lat": ..., "lng": ... }, "rider_capacity": 2 }` returns `{ "riders": [{ "id", "token", "capacity" }], "restaurants": [{ "id", "token" }], "customers": [{ "id", "token" }] }`. Seeded riders start online at the `near` location with the requested capacity, so dispatch has immediately usable riders.
- **Poll offers:** `GET /api/riders/:id/offers` returns `{ "offers": [{ "offer_id", "order_id" }] }` for that rider's pending, unexpired offers.
- **Payment webhook:** `POST /api/payments/webhook` with body `{ "id", "type": "payment.succeeded", "data": { "order_id", "amount" } }` and header `X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>`, where the secret is the deployment's `PAYMENT_WEBHOOK_SECRET` environment variable.

---

## 8. Deployment

Docker Compose runs two services on a private network:

| Service       | Image                                                                                  | Exposure                                  |
|---------------|----------------------------------------------------------------------------------------|-------------------------------------------|
| `app`         | Built from this repo (layer-cached Dockerfile: dependencies first, then sources)       | Host port `8080` only                     |
| `db`          | PostGIS-enabled PostgreSQL                                                             | No host port; named volume for data       |

Configuration is entirely through environment variables (`DB_*` database settings, `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, `ENABLE_EVAL_ACTORS`); a `.env.example` documents every variable. The database service has a health check and the app waits for it (`service_healthy`), avoiding first-boot connection-refused crash loops. Inside the Compose network the app reaches the database by service name.

```bash
docker compose up --build
```

---

## 9. Testing strategy

- **Integration tests for dispatch races:** parallel accept attempts against one offer assert exactly one winner, no double assignment, and no capacity overshoot — run against a real (containerised) PostgreSQL/PostGIS, since locking behaviour differs from embedded test databases.
- **State machine & idempotency tests:** illegal transitions rejected; repeated `Idempotency-Key` returns the same order; restaurant accept before payment is rejected.
- **Webhook tests:** forged signature rejected, stale timestamp rejected, replayed event acknowledged without double processing, wrong amount rejected.
- **Load sanity check:** a simulator script creates ~200 orders and ~100 moving riders to exercise dispatch and tracking end-to-end.
