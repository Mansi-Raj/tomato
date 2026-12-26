# Tomato Backend — Order Dispatch & Live Tracking Backend (`tamato_backend`)

A high-concurrency food delivery backend built with **Java 25**, **Spring Boot 4.2**, **PostgreSQL**, **Redis**, and **LangChain4j**. Designed as a modular monolith handling high-frequency rider location pings, race-safe asynchronous dispatch, real-time SSE order tracking with dynamic ETA, HMAC-verified payment webhooks, and tool-calling AI support.

---

## Architecture Overview

| Module | Tech / Backing Store | Responsibility |
| :--- | :--- | :--- |
| **Auth & Security (M1)** | Spring Security + JJWT | Stateless JWT auth for 4 roles (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), Bean Validation (`@Valid`), and one consistent JSON `ApiError` format. |
| **Order API (M2)** | PostgreSQL + Flyway | Enforces legal order transitions (`PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED` / `CANCELLED`) and `Idempotency-Key` deduplication. |
| **Rider Locations (M3)** | Redis `GEO` + 60s TTL | Ingests 5-second GPS pings into `riders:geo`. Riders silent for 60 seconds automatically expire (`rider:alive:{id}`) and are treated as offline. |
| **Async Dispatch (M4)** | Redis Streams + PostgreSQL `FOR UPDATE` | `READY` orders publish to `stream:dispatch` (never dispatched inside HTTP). A background worker offers to the nearest online rider (30s timeout). Acceptance uses ordered `PESSIMISTIC_WRITE` locks (`Order` then `Rider`) to guarantee zero double-assignments and strict capacity enforcement. |
| **Live Tracking (M5)** | Redis Pub/Sub + Spring `SseEmitter` | Streams real-time order status, rider coordinates, and Haversine ETA updates to customers over Server-Sent Events (SSE). |
| **Payments (M6)** | Raw-body HMAC-SHA256 + PostgreSQL | Verifies `X-Signature` in constant time, deduplicates via `webhook_events`, and is the sole path allowed to transition `PLACED → ACCEPTED`. |
| **AI Support (M7)** | LangChain4j + Gemini 2.5 Flash | Answers customer queries strictly via `@Tool` calls against live PostgreSQL/Redis state and classifies ops delay reasons. |

---

## Tech Stack

- **Runtime:** Java 25 (Virtual Threads enabled)
- **Framework:** Spring Boot 4.2.x (Web, Data JPA, Data Redis, Security, Validation)
- **Database:** PostgreSQL 17 + Flyway Migrations
- **Cache / Geo / Queue / PubSub:** Redis 7
- **AI Support:** LangChain4j + Google Gemini 2.5 Flash
- **API Docs:** `springdoc-openapi` (Swagger UI at `/docs`)
- **Testing:** JUnit 5, MockMvc, Testcontainers (PostgreSQL + Redis)

---

## Local Setup

### Prerequisites

- JDK 25
- Docker & Docker Compose
- Python 3.10+ (optional, for the G2 simulator)

### 1. Clone & Configure Environment

```bash
git clone [https://github.com/Mansi-Raj/tamato_backend.git](https://github.com/Mansi-Raj/tamato_backend.git)
cd tamato_backend
cp .env.example .env
```

Update `.env` with your local credentials (never commit `.env`).

### 2. Start PostgreSQL & Redis

```bash
docker compose up -d
```

### 3. Run the Application

```bash
./mvnw spring-boot:run
```

Flyway automatically applies `V1__init_schema.sql` on startup.  
Interactive OpenAPI documentation is available at: **`http://localhost:8080/docs`**

---

## Environment Variables

| Variable | Required | Default | Description |
| :--- | :--- | :--- | :--- |
| `PORT` | No | `8080` | HTTP server port |
| `DB_HOST` | Yes | `localhost` | PostgreSQL host |
| `DB_PORT` | Yes | `5432` | PostgreSQL port |
| `DB_NAME` | Yes | `tomato_live` | PostgreSQL database name |
| `DB_USER` | Yes | — | PostgreSQL username |
| `DB_PASSWORD` | Yes | — | PostgreSQL password |
| `REDIS_HOST` | Yes | `localhost` | Redis host |
| `REDIS_PORT` | Yes | `6379` | Redis port |
| `JWT_SECRET` | Yes | — | HS256 signing key (minimum 32 characters) |
| `WEBHOOK_SECRET` | Yes | `whsec_aiopen_r2_test` | HMAC-SHA256 secret for `POST /api/payments/webhook` |
| `EVAL_MODE` | No | `false` | Set `true` to enable `POST /api/eval/actors` |
| `GEMINI_API_KEY` | No | — | Google AI Studio key for LangChain4j (falls back to deterministic tool summary if unset) |

---

## API Contract & Test Hooks

| Method | Endpoint | Auth / Role | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/eval/actors` | Public (`EVAL_MODE=true`) | Seeds riders, restaurants, and customers near `(lat, lng)` and returns IDs + JWTs |
| `POST` | `/api/orders` | `CUSTOMER` | Idempotent order creation (requires `Idempotency-Key` header) |
| `GET` | `/api/orders/:id` | Authenticated | Returns order details including `id`, `status`, `total`, and `riderId` |
| `POST` | `/api/orders/:id/status` | `RESTAURANT`, `RIDER`, `ADMIN` | Enforces state machine (`PLACED → ACCEPTED` rejected here; webhook only) |
| `POST` | `/api/payments/webhook` | `X-Signature` HMAC | Verifies `t=<unix>,v1=<hex>` on raw body and transitions `PLACED → ACCEPTED` |
| `POST` | `/api/riders/:id/location` | `RIDER`, `ADMIN` | Updates Redis GEO + 60s heartbeat + broadcasts live tracking updates |
| `GET` | `/api/riders/:id/offers` | `RIDER`, `ADMIN` | Returns active pending offers: `{"offers": [{"offer_id", "order_id"}]}` |
| `POST` | `/api/riders/:id/offers/:offerId/accept` | `RIDER`, `ADMIN` | Row-locked atomic offer acceptance |
| `GET` | `/api/orders/:id/track` | Authenticated | Real-time SSE tracking stream |
| `POST` | `/api/support/ask` | Authenticated | Tool-calling AI support + ops delay classification |
| `GET` | `/docs` | Public | OpenAPI 3 / Swagger UI |

---

## Live Tracking (SSE) Protocol

Customers subscribe to real-time order and rider updates over **Server-Sent Events (SSE)**:

- **Endpoint:** `GET /api/orders/{orderId}/track`
- **Headers:**
  - `Authorization: Bearer <JWT>`
  - `Accept: text/event-stream`
- **Event Name:** `tracking`

Upon connecting, the server immediately emits a current snapshot, followed by live updates whenever the order status changes or the assigned rider sends a 5-second GPS ping.

### Example `curl` Subscription

```bash
curl -N -H "Authorization: Bearer <CUSTOMER_JWT>" \
  http://localhost:8080/api/orders/<ORDER_ID>/track
```

### Example Event Payload

```text
event:tracking
data:{"order_id":"550e8400-e29b-41d4-a716-446655440000","status":"PICKED_UP","rider_lat":12.9724,"rider_lng":77.5958,"eta_seconds":420,"timestamp":"2026-12-27T10:15:30Z"}
```

---

## Testing & Load Simulation

### Run All Tests (Unit + MockMvc + G1 Dispatch Race Tests)

Requires Docker running for Testcontainers (PostgreSQL + Redis):

```bash
./mvnw test
```

### Run Fast Unit Tests Only (No Docker)

```bash
./mvnw test -Dtest="*StateMachineTest,*VerifierTest,*EtaCalculatorTest"
```

### Run G2 City Load Simulator (200 Orders + 100 Moving Riders)

```bash
pip install httpx
python scripts/simulate.py
```

---

## Docker Build & Run

```bash
docker build -t tamato-backend .
docker run --env-file .env -p 8080:8080 tamato-backend
```
