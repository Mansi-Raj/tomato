package com.mansi.tomato_backend.support;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.langchain4j.service.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
public class SupportService {

    private final OrderSupportTools tools;
    private final Optional<SupportAssistant> assistant;

    public SupportService(OrderSupportTools tools, Optional<SupportAssistant> assistant) {
        this.tools = tools;
        this.assistant = assistant;
    }

    public record SupportResponse(
            @JsonProperty("order_id") UUID orderId,
            String answer,
            @JsonProperty("delay_reason") String delayReason,
            String status,
            @JsonProperty("eta_seconds") Long etaSeconds,
            @JsonProperty("tools_called") List<String> toolsCalled
    ) {}

    public SupportResponse ask(UUID orderId, String question) {
        // Always fetch real snapshot for structured ops fields (status, eta, delay_reason)
        OrderSupportTools.OrderSnapshot snapshot = tools.fetchSnapshot(orderId);

        if (assistant.isEmpty()) {
            return new SupportResponse(
                    orderId,
                    buildFallbackAnswer(snapshot),
                    snapshot.delayReason(),
                    snapshot.status().name(),
                    snapshot.etaSeconds(),
                    List.of("getOrderSnapshot")
            );
        }

        try {
            Result<String> aiResult = assistant.get().answer(orderId.toString(), question);
            List<String> called = aiResult.toolExecutions().stream()
                    .map(exec -> exec.request().name())
                    .distinct()
                    .toList();

            return new SupportResponse(
                    orderId,
                    aiResult.content().trim(),
                    snapshot.delayReason(),
                    snapshot.status().name(),
                    snapshot.etaSeconds(),
                    called.isEmpty() ? List.of("getOrderSnapshot") : called
            );
        } catch (Exception ex) {
            log.warn("LangChain4j Gemini call failed, using deterministic fallback: {}", ex.getMessage());
            return new SupportResponse(
                    orderId,
                    buildFallbackAnswer(snapshot),
                    snapshot.delayReason(),
                    snapshot.status().name(),
                    snapshot.etaSeconds(),
                    List.of("getOrderSnapshot")
            );
        }
    }

    private String buildFallbackAnswer(OrderSupportTools.OrderSnapshot s) {
        String etaPart = (s.etaSeconds() != null)
                ? " Estimated arrival is about " + Math.max(1, s.etaSeconds() / 60) + " minute(s)."
                : "";
        return "Your order is currently " + s.status() + " (delay classification: " + s.delayReason() + ")." + etaPart;
    }
}