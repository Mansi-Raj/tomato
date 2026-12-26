package com.mansi.tomato_backend.tracking;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mansi.tomato_backend.order.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public record TrackingEvent(
        @JsonProperty("order_id") UUID orderId,
        OrderStatus status,
        @JsonProperty("rider_lat") Double riderLat,
        @JsonProperty("rider_lng") Double riderLng,
        @JsonProperty("eta_seconds") Long etaSeconds,
        Instant timestamp
) {}