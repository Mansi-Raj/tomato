package com.mansi.tomato_backend.rider;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mansi.tomato_backend.common.exception.DomainException;
import com.mansi.tomato_backend.dispatch.DispatchOfferRepository;
import com.mansi.tomato_backend.dispatch.OfferStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@RequiredArgsConstructor
public class RiderController {

    private final RiderGeoService riderGeoService;
    private final DispatchOfferRepository offerRepository;

    public record LocationPingRequest(
            @DecimalMin("-90.0") @DecimalMax("90.0") double lat,
            @DecimalMin("-180.0") @DecimalMax("180.0") double lng
    ) {}

    public record OfferSummary(
            @JsonProperty("offer_id") UUID offerId,
            @JsonProperty("order_id") UUID orderId
    ) {}

    public record RiderOffersResponse(List<OfferSummary> offers) {}

    @PostMapping("/{id}/location")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN')")
    public Map<String, Object> updateLocation(
            @PathVariable UUID id,
            @Valid @RequestBody LocationPingRequest req,
            Authentication auth) {

        verifySelfOrAdmin(id, auth);
        riderGeoService.updateLocation(id, req.lat(), req.lng());
        return Map.of("status", "ok", "rider_id", id, "online", true);
    }

    @GetMapping("/{id}/offers")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN')")
    public RiderOffersResponse getOffers(@PathVariable UUID id, Authentication auth) {
        verifySelfOrAdmin(id, auth);

        List<OfferSummary> offers = offerRepository
                .findByRiderIdAndStatusAndExpiresAtAfter(id, OfferStatus.PENDING, Instant.now())
                .stream()
                .map(o -> new OfferSummary(o.getId(), o.getOrderId()))
                .toList();

        return new RiderOffersResponse(offers);
    }

    private void verifySelfOrAdmin(UUID pathRiderId, Authentication auth) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin && !pathRiderId.equals(auth.getPrincipal())) {
            throw new DomainException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Cannot access another rider's resources");
        }
    }
}