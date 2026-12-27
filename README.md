# Tomato Live — High-Concurrency Food Delivery Backend

A production-grade, modular monolith backend for real-time food delivery order management, asynchronous rider dispatch, live GPS tracking over Server-Sent Events (SSE), HMAC-verified payment webhooks, and tool-calling AI customer support.

**Live Swagger UI / OpenAPI Docs:**  
https://tomato-production-46b2f3d3.up.railway.app/docs
---

## Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Language & Runtime** | Java 25 (JDK 25) |
| **Framework** | Spring Boot 4.2.x, Spring Security, Spring Data JPA |
| **Database & Migrations** | PostgreSQL 17, Flyway |
| **Caching, Geo & Messaging** | Redis 7 (`GEO`, TTL Heartbeats, Redis Streams, Pub/Sub) |
| **Authentication** | Stateless JWT (`JJWT`, HS512) with RBAC (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`) |
| **AI Support** | LangChain4j + Google Gemini 2.5 Flash (with `@Tool` function calling) |
| **API Docs** | Springdoc OpenAPI 3 (`/docs`) |
| **Testing** | JUnit 5, MockMvc, Testcontainers (PostgreSQL + Redis), Python Load Simulator |
| **Containerization & Hosting** | Multi-stage Docker (`Dockerfile`), Railway |

---

## Architecture & Core Modules (M1–M7)

- **M1 — Auth, RBAC & Unified Errors:** Stateless JWT authentication across 4 roles (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), Bean Validation, and a global `@RestControllerAdvice` returning a consistent `ApiError` JSON structure.
- **M2 — Order State Machine & Idempotency:** Strict state transitions (`PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED`) protected by an `Idempotency-Key` header to prevent duplicate orders on client retries.
- **M3 — Real-Time Rider Location & Presence:** 5-second rider GPS pings stored in Redis `GEO` sets with a 60-second TTL heartbeat (`rider:alive:{id}`) for automatic offline detection.
- **M4 — Async Dispatch & Race-Safe Acceptance:** Orders marked `READY` are pushed to a Redis Stream (`dispatch:orders`). A background `DispatchWorker` finds nearby online riders with available capacity and issues 30-second expiring offers. Concurrent offer acceptance is guarded by PostgreSQL pessimistic row locks (`SELECT ... FOR UPDATE`).
- **M5 — Live Tracking (SSE) & Dynamic ETA:** Customers stream live order status, rider coordinates, and Haversine-calculated ETA over `GET /api/orders/{id}/track` using Spring `SseEmitter` backed by Redis Pub/Sub (`channel:order:{id}`).
- **M6 — Payment Webhooks & Payment-Gated Acceptance:** Raw-body constant-time HMAC-SHA256 signature verification (`X-Signature`), exact-once idempotency via `webhook_events`, and a service-level guard blocking direct `PLACED → ACCEPTED` transitions outside of verified payment webhooks (`409 Conflict`).
- **M7 — Tool-Calling AI Support:** `POST /api/support/ask` uses LangChain4j and Gemini 2.5 Flash with live `@Tool` calls (`getOrderSnapshot`) to ground responses in real-time order state, ETA, and operational delay reasons (with a deterministic fallback if the LLM is unavailable).

---

## Key API Endpoints

| Method | Endpoint | Role / Auth | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/eval/actors` | Public (`EVAL_MODE=true`) | Seeds test customers, restaurants, and riders with JWTs |
| `POST` | `/api/orders` | `CUSTOMER` | Creates a new order (`Idempotency-Key` required) |
| `GET` | `/api/orders/{id}` | `CUSTOMER` / `RESTAURANT` / `ADMIN` | Fetches order details and current status |
| `POST` | `/api/orders/{id}/status` | `RESTAURANT` / `RIDER` | Advances order state (`READY`, `PICKED_UP`, `DELIVERED`) |
| `GET` | `/api/orders/{id}/track` | `CUSTOMER` | Live SSE stream of order status, rider GPS, and ETA |
| `POST` | `/api/payments/webhook` | HMAC (`X-Signature`) | Verifies payment webhook and moves order `PLACED → ACCEPTED` |
| `POST` | `/api/riders/{id}/location` | `RIDER` | Updates rider GPS in Redis `GEO` and refreshes 60s heartbeat |
| `GET` | `/api/riders/{id}/offers` | `RIDER` | Lists active pending dispatch offers for the rider |
| `POST` | `/api/riders/{id}/offers/{offerId}/accept` | `RIDER` | Race-safe acceptance of a dispatch offer |
| `POST` | `/api/support/ask` | `CUSTOMER` | AI support assistant grounded in live order/rider data |

---

## Environment Variables

| Variable | Description | Example / Default |
| :--- | :--- | :--- |
| `PORT` | HTTP server port | `8080` |
| `DB_HOST` | PostgreSQL host | `localhost` |
| `DB_PORT` | PostgreSQL port | `5432` |
| `DB_NAME` | PostgreSQL database name | `tomato` |
| `DB_USER` | PostgreSQL username | `postgres` |
| `DB_PASSWORD` | PostgreSQL password | `postgres` |
| `REDIS_HOST` | Redis host | `localhost` |
| `REDIS_PORT` | Redis port | `6379` |
| `REDIS_PASSWORD` | Redis password (blank for local) | *(empty)* |
| `JWT_SECRET` | Random 32+ char secret for HS512 JWT signing | *(required)* |
| `WEBHOOK_SECRET` | Shared secret for HMAC-SHA256 `X-Signature` | `whsec_aiopen_r2_test` |
| `EVAL_MODE` | Enables `/api/eval/actors` seeding endpoint | `true` |
| `GEMINI_API_KEY` | Google AI Studio API key for Gemini 2.5 Flash | *(optional — falls back cleanly)* |

---

## Running Locally

### Prerequisites

- Docker & Docker Compose (or local PostgreSQL 17 + Redis 7)
- JDK 25 (if running outside Docker)

### 1. Clone the Repository

```bash
git clone [https://github.com/Mansi-Raj/tomato.git](https://github.com/Mansi-Raj/tomato.git)
cd tomato/tomato-backend
```

### 2. Start PostgreSQL & Redis

```bash
docker compose up -d postgres redis
```

### 3. Run the Application

```bash
./mvnw spring-boot:run
```

Swagger UI will be available at `http://localhost:8080/docs`.

### Build & Run with Docker

```bash
docker build -t tamato-backend:latest .
docker run -p 8080:8080 --env-file .env tamato-backend:latest
```

---

## Testing & Load Simulation

### Automated Test Suite (Unit, MockMvc & G1 Race Tests)

Runs `OrderStateMachineTest`, `HmacSignatureVerifierTest`, `EtaCalculatorTest`, `ApiIntegrationTest`, and `DispatchRaceIntegrationTest` (Testcontainers + `CountDownLatch` concurrent offer acceptance):

```bash
./mvnw test
```

### G2 City Load Simulator (200 Orders, 100 Moving Riders)

Simulates 100 riders pinging GPS every 5 seconds and 200 concurrent orders flowing through payment webhooks, async dispatch, and rider acceptance:

```bash
python scripts/simulate.py
```

*(Update `BASE_URL` at the top of `scripts/simulate.py` to test against either `http://localhost:8080` or the live Railway URL.)*

---

## Deployment (Railway)

- **Root Directory:** `/tomato-backend`
- **Build:** Multi-stage `Dockerfile` (Eclipse Temurin JDK 25 → JRE 25)
- **Reverse Proxy:** `server.forward-headers-strategy: framework` enabled so Swagger UI generates `https://` requests behind Railway's TLS terminator.
- **Services:** Spring Boot API + Railway Managed PostgreSQL + Railway Managed Redis.

---

## AI Assistance Disclosure

AI tools (**Google Gemini** and **Claude**) were used as development assistants during this project—specifically for:

- **Debugging & Error Fixing:** Diagnosing compilation errors, Spring Security/Swagger proxy configuration issues, and cloud deployment failures (e.g., Railway Redis/PostgreSQL wiring).
- **Unblocking & Edge Cases:** Brainstorming solutions when stuck on concurrency edge cases, HMAC-SHA256 webhook verification, and Redis Stream dispatch logic.
- **Testing & Documentation:** Drafting test scaffolding, load-testing scripts, and refining project documentation.

All architecture decisions, final code integration, local and live end-to-end verification, and deployment were reviewed and validated manually.
