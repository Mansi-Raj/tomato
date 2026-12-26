package com.mansi.tomato_backend.support;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/support")
@RequiredArgsConstructor
public class SupportController {

    private final SupportService supportService;

    public record AskSupportRequest(
            @NotNull @JsonProperty("order_id") UUID orderId,
            @NotBlank String question
    ) {}

    @PostMapping("/ask")
    public SupportService.SupportResponse ask(@Valid @RequestBody AskSupportRequest req) {
        return supportService.ask(req.orderId(), req.question());
    }
}