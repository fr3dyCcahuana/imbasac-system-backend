package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.output.sunat;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import static org.assertj.core.api.Assertions.*;
class FiscalGiftEmissionResultTest {
    private final SunatEmissionResultParser parser = new SunatEmissionResultParser(new ObjectMapper());
    @Test void localValidationDoesNotBecomeADefinitiveSunatRejection() {
        var result = parser.parse("{\"code\":\"GIFT_VALIDATION_FAILED\",\"error\":\"Línea 2: corrige el valor referencial.\"}", LocalDateTime.now());
        assertThat(result.getStatus()).isEqualTo("ERROR");
        assertThat(result.getCode()).isEqualTo("GIFT");
        assertThat(result.isRejected()).isFalse();
        assertThat(result.getDescription()).contains("Línea 2");
    }
    @Test void missingReplyRemainsAnUncertainCommunicationResult() {
        var result = parser.parse(null, LocalDateTime.now());
        assertThat(result.isCommunicationError()).isTrue();
        assertThat(result.isRejected()).isFalse();
    }
}
