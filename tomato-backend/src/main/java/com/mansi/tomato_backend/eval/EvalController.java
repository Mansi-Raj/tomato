package com.mansi.tomato_backend.eval;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mansi.tomato_backend.auth.JwtService;
import com.mansi.tomato_backend.auth.Role;
import com.mansi.tomato_backend.auth.User;
import com.mansi.tomato_backend.auth.UserRepository;
import com.mansi.tomato_backend.rider.Rider;
import com.mansi.tomato_backend.rider.RiderGeoService;
import com.mansi.tomato_backend.rider.RiderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@RestController
@RequestMapping("/api/eval")
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
@RequiredArgsConstructor
public class EvalController {

    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final RiderGeoService riderGeoService;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;

    // --- Request & Response DTOs matching the exact brief contract ---
    public record NearLocation(double lat, double lng) {}

    public record EvalActorsRequest(
            int riders,
            int restaurants,
            int customers,
            NearLocation near,
            @JsonProperty("rider_capacity") Integer riderCapacity
    ) {}

    public record RiderActor(UUID id, String token, int capacity) {}
    public record BasicActor(UUID id, String token) {}

    public record EvalActorsResponse(
            List<RiderActor> riders,
            List<BasicActor> restaurants,
            List<BasicActor> customers
    ) {}

    @PostMapping("/actors")
    @Transactional
    public EvalActorsResponse createActors(@RequestBody EvalActorsRequest req) {
        int capacity = (req.riderCapacity() != null && req.riderCapacity() > 0) ? req.riderCapacity() : 2;
        double baseLat = (req.near() != null) ? req.near().lat() : 12.9716;
        double baseLng = (req.near() != null) ? req.near().lng() : 77.5946;
        String dummyHash = passwordEncoder.encode("eval-pass");

        List<RiderActor> riderActors = new ArrayList<>();
        for (int i = 0; i < req.riders(); i++) {
            User user = createUser(Role.RIDER, dummyHash);
            riderRepository.save(Rider.builder()
                    .userId(user.getId())
                    .capacity(capacity)
                    .activeOrders(0)
                    .build());

            // Seed rider slightly scattered (~0-500m) around "near" so nearest-rider matching is realistic
            double offsetLat = ThreadLocalRandom.current().nextDouble(-0.004, 0.004);
            double offsetLng = ThreadLocalRandom.current().nextDouble(-0.004, 0.004);
            riderGeoService.updateLocation(user.getId(), baseLat + offsetLat, baseLng + offsetLng);

            String token = jwtService.generateToken(user.getId(), Role.RIDER);
            riderActors.add(new RiderActor(user.getId(), token, capacity));
        }

        List<BasicActor> restaurantActors = new ArrayList<>();
        for (int i = 0; i < req.restaurants(); i++) {
            User user = createUser(Role.RESTAURANT, dummyHash);
            restaurantActors.add(new BasicActor(user.getId(), jwtService.generateToken(user.getId(), Role.RESTAURANT)));
        }

        List<BasicActor> customerActors = new ArrayList<>();
        for (int i = 0; i < req.customers(); i++) {
            User user = createUser(Role.CUSTOMER, dummyHash);
            customerActors.add(new BasicActor(user.getId(), jwtService.generateToken(user.getId(), Role.CUSTOMER)));
        }

        return new EvalActorsResponse(riderActors, restaurantActors, customerActors);
    }

    private User createUser(Role role, String passwordHash) {
        UUID id = UUID.randomUUID();
        return userRepository.save(User.builder()
                .id(id)
                .email(role.name().toLowerCase() + "-" + id.toString().substring(0, 8) + "@tomato.test")
                .passwordHash(passwordHash)
                .role(role)
                .build());
    }
}