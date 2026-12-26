package com.mansi.tomato_backend.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, UUID> {

    List<DispatchOffer> findByRiderIdAndStatusAndExpiresAtAfter(UUID riderId, OfferStatus status, Instant now);

    List<DispatchOffer> findByStatusAndExpiresAtBefore(OfferStatus status, Instant now);

    List<DispatchOffer> findByOrderId(UUID orderId);
}