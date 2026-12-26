package com.mansi.tomato_backend.dispatch;

import com.mansi.tomato_backend.order.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class OfferExpiryScheduler {

    private final DispatchOfferRepository offerRepository;
    private final StringRedisTemplate redisTemplate;

    @Scheduled(fixedDelay = 3000)
    @Transactional
    public void expireTimedOutOffers() {
        List<DispatchOffer> expired = offerRepository
                .findByStatusAndExpiresAtBefore(OfferStatus.PENDING, Instant.now());

        for (DispatchOffer offer : expired) {
            offer.setStatus(OfferStatus.EXPIRED);
            offerRepository.save(offer);

            // Re-queue order for the next nearest rider
            redisTemplate.opsForStream().add(
                    MapRecord.create(
                            OrderService.DISPATCH_STREAM_KEY,
                            Map.of("orderId", offer.getOrderId().toString())
                    )
            );
            log.info("Offer {} expired; re-queued order {}", offer.getId(), offer.getOrderId());
        }
    }
}