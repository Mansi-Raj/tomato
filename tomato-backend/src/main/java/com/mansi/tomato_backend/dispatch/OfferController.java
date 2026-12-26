package com.mansi.tomato_backend.dispatch;

import com.mansi.tomato_backend.common.exception.DomainException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@RequiredArgsConstructor
public class OfferController {

    private final OfferService offerService;

    @PostMapping("/{id}/offers/{offerId}/accept")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN')")
    public OfferService.AcceptOfferResponse acceptOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId,
            Authentication auth) {

        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin && !id.equals(auth.getPrincipal())) {
            throw new DomainException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Cannot accept another rider's offer");
        }

        return offerService.acceptOffer(id, offerId);
    }
}