package com.mansi.tomato_backend.payment;

import com.mansi.tomato_backend.common.exception.DomainException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacSignatureVerifierTest {

    private static final String SECRET = "whsec_aiopen_r2_test";
    private final HmacSignatureVerifier verifier = new HmacSignatureVerifier(SECRET);

    @Test
    void validSignature_passes() throws Exception {
        String ts = "1735200000";
        byte[] body = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\"}".getBytes(StandardCharsets.UTF_8);
        String header = "t=" + ts + ",v1=" + sign(ts, body);

        assertThatCode(() -> verifier.verify(header, body)).doesNotThrowAnyException();
    }

    @Test
    void tamperedBody_throwsUnauthorized() throws Exception {
        String ts = "1735200000";
        byte[] original = "{\"id\":\"evt_1\",\"amount\":100}".getBytes(StandardCharsets.UTF_8);
        byte[] tampered = "{\"id\":\"evt_1\",\"amount\":999}".getBytes(StandardCharsets.UTF_8);
        String header = "t=" + ts + ",v1=" + sign(ts, original);

        assertThatThrownBy(() -> verifier.verify(header, tampered))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getStatus())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void missingOrMalformedHeader_throwsUnauthorized() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> verifier.verify(null, body))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getCode())
                .isEqualTo("MISSING_SIGNATURE");

        assertThatThrownBy(() -> verifier.verify("v1=abcdef", body))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getCode())
                .isEqualTo("INVALID_SIGNATURE_FORMAT");
    }

    private String sign(String ts, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((ts + ".").getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(mac.doFinal(body));
    }
}