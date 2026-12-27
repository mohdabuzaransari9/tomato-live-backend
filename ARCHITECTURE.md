# Tomato Live — Architecture

Order dispatch and live-tracking backend for a food-delivery platform. When food is ready, the system assigns the nearest available rider, prevents double assignment, respects rider capacity, and lets customers track rider location and ETA in real time.

## 1. Overview

| Aspect | Detail |
|---|---|
| **Style** | Modular monolith (one deployable Spring Boot app) |
| **Stack** | Java 21, Spring Boot 3.5, PostgreSQL 18 + PostGIS |
| **Realtime** | Server-Sent Events (SSE) for per-order tracking |
| **Auth** | Stateless JWT, role-based (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`) |
| **Deployment** | Dockerized app on Render + Neon PostgreSQL/PostGIS |
| **Docs** | OpenAPI/Swagger UI at `/docs` |

## 2. System architecture

```mermaid
flowchart TB
    subgraph Actors["Actors"]
        C[Customer]
        R[Restaurant]
        D[Rider]
        A[Admin]
        P[Payment Provider]
    end

    subgraph App["Tomato Live (Spring Boot modular monolith)"]
        API[Controllers + DTO validation]
        SEC[JWT filter + SecurityConfig]
        OS[OrderService]
        PS[PaymentService]
        RS[RiderService]
        OF[OfferService / DispatchService]
        DW["DispatchWorker (scheduled + async)"]
        TS[TrackingService / SSE]
        SS["SupportService (tool-grounded answers)"]
    end

    DB[(PostgreSQL + PostGIS)]

    C --> API
    R --> API
    D --> API
    A --> API
    P -->|signed webhook| API
    API --> SEC
    API --> OS
    API --> PS
    API --> RS
    API --> TS
    API --> SS
    DW -->|poll READY unassigned orders| OF
    OS --> DB
    PS --> DB
    RS --> DB
    OF --> DB
    TS --> DB
    SS --> DB
    TS -->|SSE updates| C
```

The dispatch queue is database-backed: a `READY` order with no assigned rider is work for the dispatch worker. The HTTP request only changes state; offer creation happens asynchronously.

## 3. Data model

```mermaid
erDiagram
    APP_USER ||--o| CUSTOMER : has
    APP_USER ||--o| RESTAURANT : has
    APP_USER ||--o| RIDER : has
    CUSTOMER ||--o{ ORDERS : places
    RESTAURANT ||--o{ ORDERS : receives
    RIDER ||--o{ ORDERS : assigned
    ORDERS ||--o{ ORDER_ITEM : contains
    ORDERS ||--o{ OFFER : creates
    RIDER ||--o{ OFFER : receives
    ORDERS ||--o| PAYMENT : has

    APP_USER {
        Long id PK
        String name
        String email
        String passwordHash
    }
    CUSTOMER {
        Long id PK
        Long user_id FK
        Double rating
    }
    RESTAURANT {
        Long id PK
        Long user_id FK
        String name
        Point location
        Boolean open
    }
    RIDER {
        Long id PK
        Long user_id FK
        Point currentLocation
        Instant lastLocationAt
        Integer capacity
        Boolean available
    }
    ORDERS {
        Long id PK
        Long customer_id FK
        Long restaurant_id FK
        Long assigned_rider_id FK
        OrderStatus status
        PaymentStatus paymentStatus
        Point deliveryLocation
        BigDecimal total
        String idempotencyKey
        Instant createdAt
    }
    ORDER_ITEM {
        Long id PK
        Long order_id FK
        String name
        Integer quantity
        BigDecimal price
    }
    OFFER {
        Long id PK
        Long order_id FK
        Long rider_id FK
        OfferStatus status
        Instant expiresAt
    }
    PAYMENT {
        Long id PK
        Long order_id FK
        BigDecimal amount
        PaymentStatus status
        String providerRef
    }
    PROCESSED_EVENT {
        String eventId PK
        String type
        Instant processedAt
    }
```

Notes:

- Rider location is the latest PostGIS `Point` (SRID 4326) on the rider row; each ping overwrites it (no history table).
- `orders` has a unique constraint on `(customer_id, idempotencyKey)`.
- `processed_events.eventId` is the webhook idempotency key.

## 4. Core flows

### Order creation (idempotent)

`POST /api/orders` requires `Idempotency-Key`. If the same customer repeats the key, the existing order is returned. A DB unique constraint protects against concurrent duplicates.

### Payment webhook

`POST /api/payments/webhook` verifies `X-Signature: t=<unix>,v1=<hex HMAC-SHA256(secret, "<t>.<rawBody>")>` with a 5-minute timestamp tolerance. The raw event id is stored in `processed_events` so replayed deliveries are acknowledged (`duplicate: true`) without double-processing. Amount must match the order total; only then payment/order becomes `SUCCEEDED`.

### Dispatch

When a restaurant marks an order `READY`, no assignment happens in the HTTP request. `DispatchWorker` runs scheduled async jobs:

1. Poll READY unassigned orders.
2. Query nearest available riders via PostGIS (`ST_DWithin` + distance ordering, limited candidates) where rider is available and recently online (`lastLocationAt` within 60s).
3. Pick the first eligible rider with remaining capacity and no conflicting pending offer.
4. Create one `PENDING` offer with 30s expiry.
5. If expired, mark `EXPIRED` and let the next poll offer the order to the next eligible rider.

### Race-safe offer accept

`POST /api/riders/{id}/offers/{offerId}/accept` is transactional and uses pessimistic row locks (`order`, `offer`, `rider`). Inside the lock it re-checks: offer belongs to rider, offer is pending/unexpired, order is READY and unassigned, rider is available, and rider active load (`READY`/`PICKED_UP`) is below capacity. Then it assigns the rider, accepts the offer, expires other pending offers for the same order, and publishes tracking after commit. A concurrent accept fails safely with conflict.

### Order state machine

`PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED`
Cancellation rules: customer/restaurant can cancel in `PLACED`/`ACCEPTED`; only admin can cancel in `READY`; `PICKED_UP` cannot be cancelled. Restaurant accepts only after payment succeeds.

### Live tracking (SSE)

`GET /api/orders/{id}/track` opens an SSE stream (30-minute timeout). It sends the current snapshot first (`event: update`), then pushes updates on status/location changes. Payload includes order status, rider location, ETA minutes, and timestamp. ETA is haversine distance (rider's latest location to the delivery point) at 25 km/h. For browser `EventSource`, which cannot set headers, authentication is also accepted via `?token=<jwt>`.

### AI support (grounded)

`POST /api/support/ask` answers using internal tools over real order data: `resolveOrder`, `getOrderStatus`, `getRiderLocation`, `getEta`, `classifyDelay`. It does not invent status/location/ETA; unknown or inaccessible orders are reported clearly.

## 5. Security

- Stateless JWT auth; passwords stored as BCrypt hashes.
- Spring Security filter chain protects APIs; service-level checks enforce role/ownership rules.
- DTO validation with `@Valid` and a global exception handler returning consistent `ApiError` JSON (`timestamp`, `status`, `code`, `message`, `subErrors`).
- Payment webhook auth is HMAC signature (not JWT).
- Per-IP token-bucket rate limiting by endpoint group (auth, order create, location, read, write) returns `429` in the same `ApiError` shape.
- `POST /api/eval/actors` is gated by `ENABLE_EVAL_ACTORS` (off by default).

## 6. Key tradeoffs

| Decision | Chosen | Why |
|---|---|---|
| Architecture | Modular monolith | Simple to deploy and debug for a solo submission |
| Dispatch queue | DB-backed worker (`@Scheduled` + bounded `@Async`) | No extra broker; easy to run locally and on Render |
| Double assignment | Pessimistic locks + in-lock rechecks | Correct under concurrent accepts |
| Offer strategy | One rider at a time, 30s TTL, then next | Matches timeout/next-rider requirement clearly |
| Location storage | Latest point overwrite | Cheap writes; enough for dispatch and tracking |
| Nearest rider query | PostGIS `ST_DWithin` + distance ordering | Uses DB spatial query; no separate geo store |
| Realtime | SSE | One-way server-to-client fits tracking |
| ETA | Haversine at 25 km/h | Always available, no external routing dependency |

Future scaling options (not implemented): Redis GEO hot cache, multi-worker order claiming with `SKIP LOCKED`, Flyway migrations.

## 7. API summary

| Endpoint | Purpose |
|---|---|
| `POST /api/auth/signup`, `POST /api/auth/login` | Register / authenticate (bearer JWT) |
| `POST /api/orders` | Create order (`Idempotency-Key`) |
| `GET /api/orders/{id}` | Get order (`id`, `status`, `total`) |
| `POST /api/orders/{id}/status` | Transition order status |
| `GET /api/orders/{id}/track` | SSE tracking stream (also `?token=<jwt>`) |
| `POST /api/riders/{id}/location` | Rider location ping |
| `GET /api/riders/{id}/offers` | List rider offers |
| `POST /api/riders/{id}/offers/{offerId}/accept` | Accept offer |
| `POST /api/payments/webhook` | Signed/idempotent payment webhook |
| `POST /api/support/ask` | Grounded support answer |
| `POST /api/eval/actors` | Eval actor seeding (env-gated) |
| `GET /actuator/health` | Health check |
| `/docs` | Swagger UI |

## 8. Deployment & testing

- Docker Compose runs app + PostGIS locally. Production runs as a Dockerized service on Render with Neon PostgreSQL/PostGIS.
- Config is via environment variables (`DB_HOST_URL`, `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, `ENABLE_EVAL_ACTORS`).
- Tests cover auth, order idempotency/state machine, payment webhook signature/idempotency, dispatch race safety, SSE tracking, eval actors, and support responses.

```bash
./mvnw test
```
