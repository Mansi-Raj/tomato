package com.mansi.tomato_backend.rider;

import lombok.RequiredArgsConstructor;

import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Point;
import org.springframework.data.geo.Metrics;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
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

    public Optional<Point> getLocation(UUID riderId) {
        List<Point> points = redisTemplate.opsForGeo().position(RIDERS_GEO_KEY, riderId.toString());
        if (points == null || points.isEmpty() || points.getFirst() == null) {
            return Optional.empty();
        }
        return Optional.of(points.getFirst());
    }

    /**
     * Returns nearest ONLINE rider IDs sorted by distance ascending.
     */
    public List<UUID> findNearestOnlineRiders(double lat, double lng, double radiusKm, int limit) {
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redisTemplate.opsForGeo().search(
                RIDERS_GEO_KEY,
                GeoReference.fromCoordinate(lng, lat),
                new Distance(radiusKm, Metrics.KILOMETERS),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                        .includeDistance()
                        .sortAscending()
                        .limit(limit)
        );

        if (results == null) {
            return Collections.emptyList();
        }

        List<UUID> onlineRiders = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> result : results.getContent()) {
            if (result == null || result.getContent() == null) {
                continue;
            }
            String member = result.getContent().getName();
            if (member == null) {
                continue;
            }
            UUID riderId = UUID.fromString(member);
            if (isOnline(riderId)) {
                onlineRiders.add(riderId);
            }
        }
        return onlineRiders;
    }
}