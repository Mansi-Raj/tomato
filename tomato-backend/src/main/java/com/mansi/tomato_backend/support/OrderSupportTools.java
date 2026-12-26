package com.mansi.tomato_backend.support;

import com.mansi.tomato_backend.common.exception.DomainException;
import com.mansi.tomato_backend.dispatch.DispatchOffer;
import com.mansi.tomato_backend.dispatch.DispatchOfferRepository;
import com.mansi.tomato_backend.order.Order;
import com.mansi.tomato_backend.order.OrderRepository;
import com.mansi.tomato_backend.order.OrderStatus;
import com.mansi.tomato_backend.rider.RiderGeoService;
import com.mansi.tomato_backend.tracking.EtaCalculator;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import lombok.RequiredArgsConstructor;
import org.springframework.data.geo.Point;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class OrderSupportTools {

    private final OrderRepository orderRepository;
    private final DispatchOfferRepository offerRepository;
    private final RiderGeoService riderGeoService;
    private final EtaCalculator etaCalculator;

    public record OrderSnapshot(
            UUID orderId,
            OrderStatus status,
            UUID riderId,
            boolean riderOnline,
            Long etaSeconds,
            long minutesSinceCreated,
            long minutesSinceLastUpdate,
            int totalOffersSent,
            String delayReason
    ) {}

    @Tool("Fetches the live order status, assigned rider online state, ETA in seconds, offer count, and ops delay classification from PostgreSQL and Redis.")
    public OrderSnapshot getOrderSnapshot(
            @P("The UUID of the order to look up") String orderIdStr) {
        UUID orderId = UUID.fromString(orderIdStr);
        return fetchSnapshot(orderId);
    }

    public OrderSnapshot fetchSnapshot(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new DomainException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found"));

        Instant now = Instant.now();
        long sinceCreated = Duration.between(order.getCreatedAt(), now).toMinutes();
        long sinceUpdate = Duration.between(order.getUpdatedAt(), now).toMinutes();

        List<DispatchOffer> offers = offerRepository.findByOrderId(orderId);
        boolean riderOnline = false;
        Long etaSeconds = null;

        if (order.getRiderId() != null) {
            riderOnline = riderGeoService.isOnline(order.getRiderId());
            Point p = riderGeoService.getLocation(order.getRiderId()).orElse(null);
            if (p != null) {
                etaSeconds = etaCalculator.estimateEtaSeconds(order, p.getY(), p.getX());
            }
        }

        String delayReason = classifyDelayReason(order, riderOnline, sinceUpdate, etaSeconds);

        return new OrderSnapshot(
                order.getId(),
                order.getStatus(),
                order.getRiderId(),
                riderOnline,
                etaSeconds,
                sinceCreated,
                sinceUpdate,
                offers.size(),
                delayReason
        );
    }

    private String classifyDelayReason(Order order, boolean riderOnline, long minutesSinceUpdate, Long etaSeconds) {
        return switch (order.getStatus()) {
            case DELIVERED -> "DELIVERED";
            case CANCELLED -> "CANCELLED";
            case PLACED -> minutesSinceUpdate >= 5 ? "PAYMENT_PENDING" : "ON_TRACK";
            case ACCEPTED -> minutesSinceUpdate >= 20 ? "PREP_DELAY" : "ON_TRACK";
            case READY -> {
                if (order.getRiderId() == null) {
                    yield minutesSinceUpdate >= 3 ? "DISPATCH_WAIT" : "ON_TRACK";
                }
                yield !riderOnline ? "RIDER_OFFLINE" : (minutesSinceUpdate >= 10 ? "PICKUP_DELAY" : "ON_TRACK");
            }
            case PICKED_UP -> {
                if (!riderOnline) yield "RIDER_OFFLINE";
                yield (etaSeconds != null && etaSeconds > 1800) || minutesSinceUpdate >= 25
                        ? "TRANSIT_DELAY"
                        : "ON_TRACK";
            }
        };
    }
}