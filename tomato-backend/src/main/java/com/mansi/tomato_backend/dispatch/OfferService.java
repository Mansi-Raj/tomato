package com.mansi.tomato_backend.dispatch;

import com.mansi.tomato_backend.common.exception.DomainException;
import com.mansi.tomato_backend.order.Order;
import com.mansi.tomato_backend.order.OrderRepository;
import com.mansi.tomato_backend.order.OrderStatus;
import com.mansi.tomato_backend.rider.Rider;
import com.mansi.tomato_backend.rider.RiderGeoService;
import com.mansi.tomato_backend.rider.RiderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OfferService {

    private static final double SEARCH_RADIUS_KM = 10.0;
    private static final int MAX_CANDIDATES = 20;
    private static final long OFFER_TTL_SECONDS = 30;

    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final DispatchOfferRepository offerRepository;
    private final RiderGeoService riderGeoService;

    public record AcceptOfferResponse(
            UUID offerId,
            UUID orderId,
            UUID riderId,
            String status
    ) {}

    /**
     * Called asynchronously by DispatchWorker when an order is READY or re-queued after expiry.
     */
    @Transactional
    public void dispatchOrder(UUID orderId) {
        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.READY || order.getRiderId() != null) {
            return; // Already assigned, cancelled, or not ready
        }

        // Skip riders who already received an offer for this order (PENDING, EXPIRED, or REJECTED)
        List<DispatchOffer> existingOffers = offerRepository.findByOrderId(orderId);
        boolean hasActivePending = existingOffers.stream()
                .anyMatch(o -> o.getStatus() == OfferStatus.PENDING && o.getExpiresAt().isAfter(Instant.now()));
        if (hasActivePending) {
            return; // Already waiting on a rider to respond
        }

        Set<UUID> triedRiderIds = existingOffers.stream()
                .map(o -> o.getRiderId())
                .collect(Collectors.toSet());

        List<UUID> nearbyRiders = riderGeoService.findNearestOnlineRiders(
                order.getRestaurantLat(),
                order.getRestaurantLng(),
                SEARCH_RADIUS_KM,
                MAX_CANDIDATES
        );

        for (UUID riderId : nearbyRiders) {
            if (triedRiderIds.contains(riderId)) {
                continue;
            }

            Rider rider = riderRepository.findById(riderId).orElse(null);
            if (rider == null || rider.getActiveOrders() >= rider.getCapacity()) {
                continue;
            }

            DispatchOffer offer = offerRepository.save(DispatchOffer.builder()
                    .orderId(orderId)
                    .riderId(riderId)
                    .status(OfferStatus.PENDING)
                    .expiresAt(Instant.now().plusSeconds(OFFER_TTL_SECONDS))
                    .build());

            log.info("Created offer {} for order {} -> rider {}", offer.getId(), orderId, riderId);
            return;
        }

        log.warn("No eligible online riders found for order {} within {} km", orderId, SEARCH_RADIUS_KM);
    }

    /**
     * Race-safe offer acceptance using PostgreSQL PESSIMISTIC_WRITE locks.
     */
    @Transactional
    public AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId) {
        DispatchOffer offer = offerRepository.findById(offerId)
                .orElseThrow(() -> new DomainException(HttpStatus.NOT_FOUND, "OFFER_NOT_FOUND", "Offer not found"));

        if (!offer.getRiderId().equals(riderId)) {
            throw new DomainException(HttpStatus.FORBIDDEN, "FORBIDDEN", "This offer does not belong to you");
        }

        // Lock Order FIRST, then Rider (fixed order prevents deadlocks)
        Order order = orderRepository.findByIdForUpdate(offer.getOrderId())
                .orElseThrow(() -> new DomainException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found"));

        Rider rider = riderRepository.findByIdForUpdate(riderId)
                .orElseThrow(() -> new DomainException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND", "Rider not found"));

        // Re-validate everything inside the locked transaction
        if (offer.getStatus() != OfferStatus.PENDING || offer.getExpiresAt().isBefore(Instant.now())) {
            throw new DomainException(HttpStatus.CONFLICT, "OFFER_EXPIRED", "Offer is no longer active");
        }

        if (order.getRiderId() != null) {
            throw new DomainException(HttpStatus.CONFLICT, "ORDER_ALREADY_ASSIGNED", "Order already assigned to another rider");
        }

        if (order.getStatus() != OrderStatus.READY) {
            throw new DomainException(HttpStatus.CONFLICT, "ORDER_NOT_READY", "Order is not in READY state");
        }

        if (rider.getActiveOrders() >= rider.getCapacity()) {
            throw new DomainException(HttpStatus.CONFLICT, "RIDER_AT_CAPACITY", "Rider has reached maximum carrying capacity");
        }

        // Atomic assignment
        offer.setStatus(OfferStatus.ACCEPTED);
        offerRepository.save(offer);

        order.setRiderId(riderId);
        orderRepository.save(order);

        rider.setActiveOrders(rider.getActiveOrders() + 1);
        riderRepository.save(rider);

        return new AcceptOfferResponse(offer.getId(), order.getId(), riderId, "ACCEPTED");
    }
}