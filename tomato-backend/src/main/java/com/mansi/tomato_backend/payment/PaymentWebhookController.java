package com.mansi.tomato_backend.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mansi.tomato_backend.common.exception.DomainException;
import com.mansi.tomato_backend.order.OrderService;
import com.mansi.tomato_backend.order.OrderStatus;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
public class PaymentWebhookController {

    private final HmacSignatureVerifier signatureVerifier;
    private final WebhookEventRepository webhookEventRepository;
    private final OrderService orderService;
    private final ObjectMapper objectMapper;

    public PaymentWebhookController(
            HmacSignatureVerifier signatureVerifier,
            WebhookEventRepository webhookEventRepository,
            OrderService orderService,
            ObjectMapper objectMapper) {
        this.signatureVerifier = signatureVerifier;
        this.webhookEventRepository = webhookEventRepository;
        this.orderService = orderService;
        this.objectMapper = objectMapper;
    }

    public record PaymentData(
            @JsonProperty("order_id") UUID orderId,
            BigDecimal amount
    ) {}

    public record PaymentWebhookPayload(
            String id,
            String type,
            PaymentData data
    ) {}

    public record WebhookResponse(String status) {}

    @PostMapping("/webhook")
    @Transactional
    public ResponseEntity<WebhookResponse> handleWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestBody byte[] rawBody) {

        signatureVerifier.verify(signature, rawBody);

        PaymentWebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, PaymentWebhookPayload.class);
        } catch (Exception ex) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "INVALID_PAYLOAD", "Malformed webhook JSON");
        }

        if (payload.id() == null || payload.data() == null || payload.data().orderId() == null) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "INVALID_PAYLOAD", "Missing id or data.order_id");
        }

        if (webhookEventRepository.existsById(payload.id())) {
            return ResponseEntity.ok(new WebhookResponse("already_processed"));
        }

        try {
            webhookEventRepository.saveAndFlush(WebhookEvent.builder()
                    .eventId(payload.id())
                    .eventType(payload.type())
                    .orderId(payload.data().orderId())
                    .build());
        } catch (DataIntegrityViolationException ex) {
            return ResponseEntity.ok(new WebhookResponse("already_processed"));
        }

        if ("payment.succeeded".equals(payload.type())) {
            orderService.updateStatus(payload.data().orderId(), OrderStatus.ACCEPTED);
        }

        return ResponseEntity.ok(new WebhookResponse("processed"));
    }
}