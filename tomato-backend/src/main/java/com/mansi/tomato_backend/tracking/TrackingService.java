package com.mansi.tomato_backend.tracking;

import com.mansi.tomato_backend.order.Order;
import com.mansi.tomato_backend.order.OrderRepository;
import com.mansi.tomato_backend.order.OrderStatus;
import com.mansi.tomato_backend.rider.RiderGeoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
@Service
@RequiredArgsConstructor
public class TrackingService implements MessageListener {

    public static final String CHANNEL_PREFIX = "channel:order:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final OrderRepository orderRepository;
    private final RiderGeoService riderGeoService;
    private final EtaCalculator etaCalculator;

    private final Map<UUID, CopyOnWriteArrayList<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();

    public SseEmitter subscribe(Order order) {
        // 0L = no server-side timeout (client closes when delivered)
        SseEmitter emitter = new SseEmitter(0L);
        UUID orderId = order.getId();

        emittersByOrder.computeIfAbsent(orderId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        Runnable cleanup = () -> {
            var list = emittersByOrder.get(orderId);
            if (list != null) {
                list.remove(emitter);
                if (list.isEmpty()) emittersByOrder.remove(orderId);
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        // Send initial snapshot immediately so the customer doesn't wait 5 seconds
        sendSnapshot(emitter, order);
        return emitter;
    }

    public void publishOrderUpdate(Order order, Double riderLat, Double riderLng) {
        Long eta = (riderLat != null && riderLng != null)
                ? etaCalculator.estimateEtaSeconds(order, riderLat, riderLng)
                : null;

        TrackingEvent event = new TrackingEvent(
                order.getId(), order.getStatus(), riderLat, riderLng, eta, Instant.now()
        );
        try {
            String json = objectMapper.writeValueAsString(event);
            redisTemplate.convertAndSend(CHANNEL_PREFIX + order.getId(), json);
        } catch (Exception ex) {
            log.error("Failed to publish tracking event for order {}", order.getId(), ex);
        }
    }

    public void publishRiderLocationForActiveOrders(UUID riderId, double lat, double lng) {
        List<Order> activeOrders = orderRepository.findByRiderIdAndStatusIn(
                riderId, List.of(OrderStatus.READY, OrderStatus.PICKED_UP)
        );
        for (Order order : activeOrders) {
            publishOrderUpdate(order, lat, lng);
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);

        if (!channel.startsWith(CHANNEL_PREFIX)) return;
        UUID orderId = UUID.fromString(channel.substring(CHANNEL_PREFIX.length()));

        var emitters = emittersByOrder.get(orderId);
        if (emitters == null || emitters.isEmpty()) return;

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("tracking").data(payload));
            } catch (Exception ex) {
                emitters.remove(emitter);
            }
        }
    }

    private void sendSnapshot(SseEmitter emitter, Order order) {
        Double lat = null;
        Double lng = null;
        Long eta = null;

        if (order.getRiderId() != null) {
            Point p = riderGeoService.getLocation(order.getRiderId()).orElse(null);
            if (p != null) {
                lat = p.getY(); // latitude
                lng = p.getX(); // longitude
                eta = etaCalculator.estimateEtaSeconds(order, lat, lng);
            }
        }

        TrackingEvent snapshot = new TrackingEvent(
                order.getId(), order.getStatus(), lat, lng, eta, Instant.now()
        );
        try {
            emitter.send(SseEmitter.event()
                    .name("tracking")
                    .data(objectMapper.writeValueAsString(snapshot)));
        } catch (Exception ignored) {
            emitter.complete();
        }
    }
}