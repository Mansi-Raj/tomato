-- 1. Users (M1: Auth & 4 Roles)
CREATE TABLE users (
    id            UUID PRIMARY KEY,
    email         VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(32)  NOT NULL CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- 2. Riders (M3 & M4: Capacity & Active Order Count)
CREATE TABLE riders (
    user_id       UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    capacity      INT          NOT NULL DEFAULT 2 CHECK (capacity > 0),
    active_orders INT          NOT NULL DEFAULT 0 CHECK (active_orders >= 0),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_rider_capacity CHECK (active_orders <= capacity)
);

-- 3. Orders (M2: State Machine & Coordinates for Dispatch/ETA)
CREATE TABLE orders (
    id             UUID PRIMARY KEY,
    customer_id    UUID           NOT NULL REFERENCES users(id),
    restaurant_id  UUID           NOT NULL REFERENCES users(id),
    rider_id       UUID           REFERENCES riders(user_id),
    status         VARCHAR(32)    NOT NULL CHECK (status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')),
    total          NUMERIC(10, 2) NOT NULL CHECK (total >= 0),
    restaurant_lat DOUBLE PRECISION NOT NULL,
    restaurant_lng DOUBLE PRECISION NOT NULL,
    customer_lat   DOUBLE PRECISION NOT NULL,
    customer_lng   DOUBLE PRECISION NOT NULL,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_orders_status ON orders(status);
CREATE INDEX idx_orders_rider_active ON orders(rider_id) WHERE status IN ('READY', 'PICKED_UP');

-- 4. Dispatch Offers (M4: 30-second Offer Lifecycle)
CREATE TABLE dispatch_offers (
    id         UUID PRIMARY KEY,
    order_id   UUID        NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    rider_id   UUID        NOT NULL REFERENCES riders(user_id) ON DELETE CASCADE,
    status     VARCHAR(32) NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REJECTED')),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Fast lookup for GET /api/riders/:id/offers
CREATE INDEX idx_offers_rider_pending ON dispatch_offers(rider_id, status) WHERE status = 'PENDING';
-- Fast lookup for the 30s expiry scheduler
CREATE INDEX idx_offers_pending_expiry ON dispatch_offers(expires_at) WHERE status = 'PENDING';

-- 5. Idempotency Keys (M2: Safe Retries on POST /api/orders)
CREATE TABLE idempotency_keys (
    id              UUID PRIMARY KEY,
    customer_id     UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    idempotency_key VARCHAR(255) NOT NULL,
    order_id        UUID        NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_customer_idempotency UNIQUE (customer_id, idempotency_key)
);

-- 6. Webhook Events (M6: Exactly-Once Payment Processing)
CREATE TABLE webhook_events (
    event_id     VARCHAR(255) PRIMARY KEY,
    event_type   VARCHAR(64)  NOT NULL,
    order_id     UUID         NOT NULL REFERENCES orders(id),
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);