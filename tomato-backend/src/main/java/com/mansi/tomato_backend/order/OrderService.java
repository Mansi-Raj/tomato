package com.mansi.tomato_backend.order;

import com.mansi.tomato_backend.common.exception.DomainException;
import com.mansi.tomato_backend.rider.RiderRepository;
import com.mansi.tomato_backend.tracking.TrackingService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderService {

    public static final String DISPATCH_STREAM_KEY = "stream:dispatch";

    private final OrderRepository orderRepository;
    private final IdempotencyRecordRepository idempotencyRepository;
    private final RiderRepository riderRepository;
    private final OrderStateMachine stateMachine;
    private final StringRedisTemplate redisTemplate;
    private final TrackingService trackingService;

    public record CreateOrderRequest(
            UUID restaurantId,
            BigDecimal total,
            double restaurantLat,
            double restaurantLng,
            double customerLat,
            double customerLng
    ) {}

    public record OrderResponse(
            UUID id,
            UUID customerId,
            UUID restaurantId,
            UUID riderId,
            OrderStatus status,
            BigDecimal total
    ) {
        public static OrderResponse from(Order o) {
            return new OrderResponse(
                    o.getId(), o.getCustomerId(), o.getRestaurantId(),
                    o.getRiderId(), o.getStatus(), o.getTotal()
            );
        }
    }

    @Transactional
    public OrderResponse createOrder(UUID customerId, String idempotencyKey, CreateOrderRequest req) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "MISSING_IDEMPOTENCY_KEY", "Idempotency-Key header is required");
        }

        var existing = idempotencyRepository.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey);
        if (existing.isPresent()) {
            Order order = orderRepository.findById(existing.get().getOrderId())
                    .orElseThrow(() -> new DomainException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found"));
            return OrderResponse.from(order);
        }

        Order order = orderRepository.save(Order.builder()
                .customerId(customerId)
                .restaurantId(req.restaurantId())
                .status(OrderStatus.PLACED)
                .total(req.total())
                .restaurantLat(req.restaurantLat())
                .restaurantLng(req.restaurantLng())
                .customerLat(req.customerLat())
                .customerLng(req.customerLng())
                .build());

        try {
            idempotencyRepository.saveAndFlush(IdempotencyRecord.builder()
                    .customerId(customerId)
                    .idempotencyKey(idempotencyKey)
                    .orderId(order.getId())
                    .build());
        } catch (DataIntegrityViolationException ex) {
            var raced = idempotencyRepository.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                    .orElseThrow(() -> ex);
            Order original = orderRepository.findById(raced.getOrderId()).orElseThrow();
            return OrderResponse.from(original);
        }

        return OrderResponse.from(order);
    }

    // Called by OrderController (POST /api/orders/:id/status)
    @Transactional
    public OrderResponse updateStatus(UUID orderId, OrderStatus targetStatus) {
        if (targetStatus == OrderStatus.ACCEPTED) {
            throw new DomainException(
                    HttpStatus.CONFLICT,
                    "PAYMENT_REQUIRED",
                    "Orders can only transition to ACCEPTED after payment succeeds"
            );
        }
        return transitionOrder(orderId, targetStatus);
    }

    // Called ONLY by PaymentWebhookController after HMAC verification succeeds
    @Transactional
    public OrderResponse acceptAfterPayment(UUID orderId) {
        return transitionOrder(orderId, OrderStatus.ACCEPTED);
    }

    private OrderResponse transitionOrder(UUID orderId, OrderStatus targetStatus) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new DomainException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found"));

        stateMachine.validateTransition(order.getStatus(), targetStatus);
        order.setStatus(targetStatus);
        orderRepository.save(order);
        trackingService.publishOrderUpdate(order, null, null);

        if (targetStatus == OrderStatus.READY) {
            redisTemplate.opsForStream().add(
                    MapRecord.create(DISPATCH_STREAM_KEY, Map.of("orderId", order.getId().toString()))
            );
        }

        if ((targetStatus == OrderStatus.DELIVERED || targetStatus == OrderStatus.CANCELLED) && order.getRiderId() != null) {
            riderRepository.findByIdForUpdate(order.getRiderId()).ifPresent(rider -> {
                if (rider.getActiveOrders() > 0) {
                    rider.setActiveOrders(rider.getActiveOrders() - 1);
                    riderRepository.save(rider);
                }
            });
        }

        return OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new DomainException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found"));
        return OrderResponse.from(order);
    }
}