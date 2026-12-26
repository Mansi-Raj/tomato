package com.mansi.tomato_backend.dispatch;

import com.mansi.tomato_backend.order.OrderService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class DispatchWorker {

    private static final String GROUP_NAME = "dispatch-group";
    private static final String CONSUMER_NAME = "worker-1";

    private final StringRedisTemplate redisTemplate;
    private final OfferService offerService;

    @PostConstruct
    public void initStreamGroup() {
        try {
            redisTemplate.opsForStream().createGroup(
                    OrderService.DISPATCH_STREAM_KEY,
                    ReadOffset.from("0-0"),
                    GROUP_NAME
            );
        } catch (Exception ignored) {
            // Group already exists (or stream will be created on first XADD)
        }
    }

    @Scheduled(fixedDelay = 500)
    public void pollDispatchQueue() {
        try {
            @SuppressWarnings("unchecked")
            List<MapRecord<String, Object, Object>> messages = redisTemplate.opsForStream().read(
                    Consumer.from(GROUP_NAME, CONSUMER_NAME),
                    StreamReadOptions.empty().count(10).block(Duration.ofMillis(200)),
                    StreamOffset.create(OrderService.DISPATCH_STREAM_KEY, ReadOffset.lastConsumed())
            );

            if (messages == null || messages.isEmpty()) {
                return;
            }

            for (MapRecord<String, Object, Object> record : messages) {
                Object rawOrderId = record.getValue().get("orderId");
                if (rawOrderId != null) {
                    UUID orderId = UUID.fromString(rawOrderId.toString());
                    offerService.dispatchOrder(orderId);
                }
                redisTemplate.opsForStream().acknowledge(
                        OrderService.DISPATCH_STREAM_KEY,
                        GROUP_NAME,
                        record.getId()
                );
            }
        } catch (Exception ex) {
            // If stream didn't exist yet on startup, ensure group exists once first order arrives
            initStreamGroup();
            log.debug("Dispatch poll retry: {}", ex.getMessage());
        }
    }
}