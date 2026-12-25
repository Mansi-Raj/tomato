package com.mansi.tomato_backend.payment;

import com.mansi.tomato_backend.common.exception.DomainException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

@Component
public class HmacSignatureVerifier {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private final byte[] secretBytes;

    public HmacSignatureVerifier(@Value("${app.webhook.secret}") String secret) {
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
    }

    public void verify(String signatureHeader, byte[] rawBody) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new DomainException(HttpStatus.UNAUTHORIZED, "MISSING_SIGNATURE", "X-Signature header is required");
        }

        String timestamp = null;
        String providedSig = null;

        for (String part : signatureHeader.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length == 2) {
                if ("t".equals(kv[0])) timestamp = kv[1];
                if ("v1".equals(kv[0])) providedSig = kv[1];
            }
        }

        if (timestamp == null || providedSig == null) {
            throw new DomainException(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE_FORMAT", "Expected format: t=<unix>,v1=<hex>");
        }

        String expectedSig = computeHmacHex(timestamp, rawBody);

        boolean matches = MessageDigest.isEqual(
                expectedSig.getBytes(StandardCharsets.UTF_8),
                providedSig.toLowerCase().getBytes(StandardCharsets.UTF_8)
        );

        if (!matches) {
            throw new DomainException(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE", "Webhook signature verification failed");
        }
    }

    private String computeHmacHex(String timestamp, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secretBytes, HMAC_SHA256));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            byte[] digest = mac.doFinal(rawBody);
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new DomainException(HttpStatus.INTERNAL_SERVER_ERROR, "CRYPTO_ERROR", "Failed to compute HMAC");
        }
    }
}