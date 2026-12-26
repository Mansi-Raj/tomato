package com.mansi.tomato_backend.dispatch;

import com.mansi.tomato_backend.auth.Role;
import com.mansi.tomato_backend.auth.User;
import com.mansi.tomato_backend.auth.UserRepository;
import com.mansi.tomato_backend.common.exception.DomainException;
import com.mansi.tomato_backend.order.Order;
import com.mansi.tomato_backend.order.OrderRepository;
import com.mansi.tomato_backend.order.OrderStatus;
import com.mansi.tomato_backend.rider.Rider;
import com.mansi.tomato_backend.rider.RiderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
class DispatchRaceIntegrationTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @SuppressWarnings("resource") // Closed by the Testcontainers JUnit extension
    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> "test-secret-key-at-least-32-characters-long");
        registry.add("app.webhook.secret", () -> "whsec_aiopen_r2_test");
        registry.add("app.eval.enabled", () -> "true");
    }

    @Autowired private UserRepository userRepository;
    @Autowired private RiderRepository riderRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private DispatchOfferRepository offerRepository;
    @Autowired private OfferService offerService;

    @Test
    void fiveRidersRacingForOneOrder_onlyOneSucceeds() throws Exception {
        User customer = saveUser(Role.CUSTOMER);
        User restaurant = saveUser(Role.RESTAURANT);
        Order order = saveReadyOrder(customer.getId(), restaurant.getId());

        int riderCount = 5;
        List<DispatchOffer> offers = new ArrayList<>();
        for (int i = 0; i < riderCount; i++) {
            User riderUser = saveUser(Role.RIDER);
            riderRepository.save(Rider.builder().userId(riderUser.getId()).capacity(2).activeOrders(0).build());
            offers.add(offerRepository.save(DispatchOffer.builder()
                    .orderId(order.getId())
                    .riderId(riderUser.getId())
                    .status(OfferStatus.PENDING)
                    .expiresAt(Instant.now().plusSeconds(30))
                    .build()));
        }

        ExecutorService pool = Executors.newFixedThreadPool(riderCount);
        CountDownLatch ready = new CountDownLatch(riderCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        for (DispatchOffer offer : offers) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    offerService.acceptOffer(offer.getRiderId(), offer.getId());
                    successes.incrementAndGet();
                } catch (DomainException ex) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        ready.await(5, TimeUnit.SECONDS);
        start.countDown(); // Release all 5 threads simultaneously
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        assertThat(successes.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(riderCount - 1);

        Order reloaded = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(reloaded.getRiderId()).isNotNull();
    }

    @Test
    void oneRiderWithCapacityOne_racingTwoOffers_neverExceedsCapacity() throws Exception {
        User customer = saveUser(Role.CUSTOMER);
        User restaurant = saveUser(Role.RESTAURANT);
        Order order1 = saveReadyOrder(customer.getId(), restaurant.getId());
        Order order2 = saveReadyOrder(customer.getId(), restaurant.getId());

        User riderUser = saveUser(Role.RIDER);
        riderRepository.save(Rider.builder().userId(riderUser.getId()).capacity(1).activeOrders(0).build());

        DispatchOffer offer1 = offerRepository.save(DispatchOffer.builder()
                .orderId(order1.getId())
                .riderId(riderUser.getId())
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(30))
                .build());

        DispatchOffer offer2 = offerRepository.save(DispatchOffer.builder()
                .orderId(order2.getId())
                .riderId(riderUser.getId())
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(30))
                .build());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        for (DispatchOffer offer : List.of(offer1, offer2)) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    offerService.acceptOffer(riderUser.getId(), offer.getId());
                    successes.incrementAndGet();
                } catch (DomainException ex) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        assertThat(successes.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);

        Rider reloadedRider = riderRepository.findById(riderUser.getId()).orElseThrow();
        assertThat(reloadedRider.getActiveOrders()).isEqualTo(1);
    }

    private User saveUser(Role role) {
        UUID id = UUID.randomUUID();
        return userRepository.save(User.builder()
                .id(id)
                .email(role.name().toLowerCase() + "-" + id.toString().substring(0, 8) + "@race.test")
                .passwordHash("hash")
                .role(role)
                .build());
    }

    private Order saveReadyOrder(UUID customerId, UUID restaurantId) {
        return orderRepository.save(Order.builder()
                .customerId(customerId)
                .restaurantId(restaurantId)
                .status(OrderStatus.READY)
                .total(new BigDecimal("299.00"))
                .restaurantLat(12.9716)
                .restaurantLng(77.5946)
                .customerLat(12.9750)
                .customerLng(77.5990)
                .build());
    }
}