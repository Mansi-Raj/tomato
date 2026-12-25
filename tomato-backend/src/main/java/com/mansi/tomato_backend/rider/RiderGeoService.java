package com.mansi.tomato_backend.rider;

import lombok.RequiredArgsConstructor;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RiderGeoService {

    public static final String RIDERS_GEO_KEY = "riders:geo";
    private static final String ALIVE_PREFIX = "rider:alive:";
    private static final Duration HEARTBEAT_TTL = Duration.ofSeconds(60);

    private final StringRedisTemplate redisTemplate;

    public void updateLocation(UUID riderId, double lat, double lng) {
        // IMPORTANT: Redis GEOADD / Point takes (longitude, latitude) — X then Y
        redisTemplate.opsForGeo().add(RIDERS_GEO_KEY, new Point(lng, lat), riderId.toString());
        // Refresh 60-second heartbeat; if silent for 60s, key expires -> rider is offline
        redisTemplate.opsForValue().set(ALIVE_PREFIX + riderId, "1", HEARTBEAT_TTL);
    }

    public boolean isOnline(UUID riderId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(ALIVE_PREFIX + riderId));
    }
}