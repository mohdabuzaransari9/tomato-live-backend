# Tomato Live

Order dispatch and live-tracking backend for a food-delivery platform.
Spring Boot 3.5 / Java 21 modular monolith with PostgreSQL 18 + PostGIS.

- **Live API:** https://tomato-live-backend-y72v.onrender.com
- **API docs (Swagger):** https://tomato-live-backend-y72v.onrender.com/docs
- **Health:** https://tomato-live-backend-y72v.onrender.com/actuator/health
- **Repo:** https://github.com/mohdabuzaransari9/tomato-live-backend
- **Architecture:** [ARCHITECTURE.md](ARCHITECTURE.md)

## Quick start (local)

Prerequisite: Docker.

```bash
cp .env.example .env         # Compose reads .env; adjust values if needed
docker compose up --build
```

For running the app directly on the host (`./mvnw spring-boot:run`), load
`.env.local` first: `set -a; . ./.env.local; set +a`

- API: http://localhost:8080
- Docs: http://localhost:8080/docs
- Health: http://localhost:8080/actuator/health

PostgreSQL/PostGIS runs in the `db` container (volume `db-data`), the app
waits for the DB healthcheck before starting. Tables are created by
Hibernate (`ddl-auto`) for this challenge build; PostGIS is enabled on the
database. On Apple Silicon the DB image runs under `linux/amd64` emulation.

Alternative: run only the database with Docker (`docker compose up db`),
publish/point it at `localhost:5432`, then run the app on the host:

```bash
./mvnw spring-boot:run
```

Run the test suite (needs the `db` service reachable, test profile uses the
same local database settings):

```bash
./mvnw test
```

## Environment variables

See [.env.example](.env.example). Never commit real secrets.

| Variable | Purpose | Local default |
|---|---|---|
| `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL database | `tomato` |
| `APP_PORT` | Host port for the app | `8080` |
| `SPRING_PROFILES_ACTIVE` | `dev` (local host) / `prod` (Docker & Render) | `dev` |
| `JWT_SECRET` | HS256 signing secret, at least 32 chars | dev placeholder |
| `PAYMENT_WEBHOOK_SECRET` | HMAC secret for payment webhooks | challenge test secret |
| `ENABLE_EVAL_ACTORS` | Enables `POST /api/eval/actors` test hook | `false` |
| `OPENAI_API_KEY` | Optional; enables LLM verbalisation in AI support (falls back to deterministic answers without it) | empty |
| `OPENAI_MODEL` | Optional LLM model name | `gpt-4o-mini` |
| `PORT` | Platform-provided port on Render | `8080` |

## Accounts and test logins

There are no seeded users. Sign up once per role (password minimum 8
characters), then reuse the login token:

```bash
# customer
curl -s -X POST localhost:8080/api/auth/signup -H 'Content-Type: application/json' \
  -d '{"name":"Customer One","email":"customer@example.com","password":"secret123","role":"CUSTOMER"}'
curl -s -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"customer@example.com","password":"secret123"}'
```

Repeat with `"role":"RESTAURANT"` and `"role":"RIDER"` (different emails).
Access tokens are bearer JWTs valid for 24 hours. In the Swagger UI at
`/docs`, use the **Authorize** button and paste a token to try endpoints.

For automated runs, when `ENABLE_EVAL_ACTORS=true` on the server,
`POST /api/eval/actors` returns ready-to-use rider/restaurant/customer
ids **and tokens** (see the eval hook below), so no signup step is needed.

## End-to-end demo flow

1. Create actors via `/api/eval/actors` (or sign up + login for each role).
2. Rider sends a location: `POST /api/riders/{id}/location` `{lat, lng}`.
3. Customer creates an order:
   `POST /api/orders` with header `Idempotency-Key: demo-1` and body
   `{restaurant_id, items:[{name, quantity, price}], delivery_lat, delivery_lng}`.
   Response contains `id`, `status: PLACED`, `total`.
4. Payment provider webhook: `POST /api/payments/webhook` with header
   `X-Signature: t=<unix>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>`
   and body `{"id":"evt_1","type":"payment.succeeded","data":{"order_id":<id>,"amount":<total>}}`.
   Restaurant cannot accept before this succeeds.
5. Restaurant: `POST /api/orders/{id}/status` with `{status: ACCEPTED}`,
   then `{status: READY}`.
6. Dispatch worker offers the order to the nearest eligible rider for 30s.
   Rider polls `GET /api/riders/{id}/offers` and accepts:
   `POST /api/riders/{id}/offers/{offerId}/accept`.
7. Rider: status `PICKED_UP`, keep sending locations, then `DELIVERED`.
8. Customer follows live updates:
   `GET /api/orders/{id}/track` (SSE; also accepts `?token=<jwt>` for browser
   `EventSource`, which cannot set headers).
9. AI support: `POST /api/support/ask` `{question, order_id}` — answers are
   grounded in tool calls (`resolveOrder`, `getOrderStatus`,
   `getRiderLocation`, `getEta`, `classifyDelay`) and never invent a status.

## API summary

| Method & path | Purpose |
|---|---|
| `POST /api/auth/signup` | Register customer/restaurant/rider (roles `CUSTOMER`/`RESTAURANT`/`RIDER`) |
| `POST /api/auth/login` | Login, returns bearer JWT |
| `POST /api/orders` | Create order (header `Idempotency-Key`, role `CUSTOMER`) |
| `GET /api/orders/{id}` | Order details incl. `id`, `status`, `total` |
| `POST /api/orders/{id}/status` | State machine transitions by role |
| `POST /api/riders/{id}/location` | Rider GPS ping (latest point overwrite) |
| `GET /api/riders/{id}/offers` | Rider's pending dispatch offers |
| `POST /api/riders/{id}/offers/{offerId}/accept` | Accept offer (capacity + payment checked under lock) |
| `GET /api/orders/{id}/track` | SSE live tracking: status, rider location, ETA |
| `POST /api/payments/webhook` | Signed, idempotent `payment.succeeded` webhook |
| `POST /api/support/ask` | Grounded AI support / delay classification |
| `POST /api/eval/actors` | Eval hook, gated by `ENABLE_EVAL_ACTORS` |
| `GET /actuator/health` | Health check (`UP`) |
| `GET /docs` | OpenAPI / Swagger UI |

Order lifecycle: `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED`, plus
`CANCELLED` from PLACED/ACCEPTED (customer/restaurant) and from READY (admin
only). Illegal transitions return `409`. All errors use one shape:
`{timestamp, status, code, message, subErrors}`.

### Eval hook contract

`POST /api/eval/actors`
`{"riders":n,"restaurants":n,"customers":n,"near":{"lat":..,"lng":..},"rider_capacity":2}`
returns `{"riders":[{"id","token","capacity"}], "restaurants":[{"id","token"}],
"customers":[{"id","token"}]}`.

`GET /api/riders/{id}/offers` returns `{"offers":[{"offer_id","order_id"}]}`
containing only that rider's pending offers.

## Simulator (G2)

`scripts/simulate.py` (Python 3 standard library only) drives orders end to
end against any base URL with the eval hook enabled. Defaults match the
brief: 200 orders, 100 riders.

```bash
python3 scripts/simulate.py --base-url https://tomato-live-backend-y72v.onrender.com \
    --orders 200 --riders 100 --restaurants 10 --customers 10
# small smoke run:
python3 scripts/simulate.py --base-url http://localhost:8080 \
    --orders 3 --riders 2 --restaurants 1 --customers 1
```

## Feature status

| Requirement | Status | Notes |
|---|---|---|
| M1 Auth, roles, validation, consistent errors | Done | JWT (24h), role checks on every endpoint, bean validation, uniform `ApiError` |
| M2 Order state machine + idempotent create | Done | `Idempotency-Key` replay returns the same order |
| M3 Efficient location pings | Done | Only the latest point per rider is stored; riders silent >60s are treated offline |
| M4 Async nearest-rider dispatch | Done | PostGIS nearest search, one sequential 30s offer at a time, next rider on expiry, pessimistic locks prevent double assignment, capacity enforced |
| M5 Live tracking + ETA | Done | SSE events with status, rider location, ETA (distance / 25 km/h) |
| M6 Payments | Done | HMAC-verified, replay-idempotent webhook; accept only after `payment.succeeded`; amount must match order total |
| M7 AI support | Done | Deterministic tool-grounded answers + delay classification; optional LLM verbalisation with fallback |
| G1 Dispatch-race tests | Done | Parallel accept has exactly one winner; capacity and offer-rotation covered |
| G2 Simulator | Done | `scripts/simulate.py`, defaults 200 orders / 100 riders |
| Bonus: rate limiting | Done | Per-IP/group token buckets in a servlet filter (auth, order-create, location, read, write limits), `429` with the uniform error shape |

## Testing

```bash
./mvnw test
```

43 tests pass: auth, orders/idempotency/state machine, payments/webhook,
dispatch races (parallel accept, capacity, offer expiry rotation), SSE
tracking payloads, eval actors, AI support grounding, rate limiting and the
root endpoint.

## Deployment

Render (Docker web service, multi-stage jar image in `Dockerfile`) +
Neon PostgreSQL 18 with PostGIS enabled. Environment variables are set in
the Render dashboard only; no secrets live in this repository.

## AI usage log

I built this project solo and used an AI assistant as a learning and
debugging aid during development — for example to understand framework
behaviour, debug race conditions and SSE issues, think through edge cases
to test, and review documentation wording. I reviewed and approved every
change, ran the test suite locally, and verified the flows end to end
before committing. Support answers in the product itself are tool-grounded
and deterministic first; the optional LLM layer only rephrases facts
returned by those tools.
