package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.output.sunat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class SunatCatalogConfigurationTest {
    private final SunatEmissionResultParser parser = new SunatEmissionResultParser(new ObjectMapper());
    private final LocalDateTime now = LocalDateTime.of(2026, 11, 27, 1, 28);
    private static final String CATALOG_FAILURE =
            "{\"code\":\"SUNAT_CATALOG_UNAVAILABLE\",\"sent_to_sunat\":false,\"error\":\"Falta el catálogo local\"}";

    @Test void explicitPreSendFailureIsConfigurationAndKeepsTheSameSaleRetryable() {
        var result = parser.parse(CATALOG_FAILURE, now);
        assertThat(result.getStatus()).isEqualTo("ERROR");
        assertThat(result.getCode()).isEqualTo("CONFIG");
        assertThat(result.isAccepted()).isFalse();
        assertThat(result.isRejected()).isFalse();
        assertThat(result.isCommunicationError()).isFalse();
        assertThat(result.isRetryable()).isTrue();
        assertThat(result.getDescription()).contains("no se envió a SUNAT", "misma venta");
        assertThat(result.getXmlPath()).isNull();
    }

    @Test void http500WithExplicitPreSendEvidenceHasTheSameResult() {
        var result = parser.fromException(httpFailure(CATALOG_FAILURE), now);
        assertThat(result.getStatus()).isEqualTo("ERROR");
        assertThat(result.getCode()).isEqualTo("CONFIG");
        assertThat(result.isRetryable()).isTrue();
        assertThat(result.isRejected()).isFalse();
        assertThat(result.isCommunicationError()).isFalse();
    }

    @Test void anUnknownHttp500RemainsUncertain() {
        var result = parser.fromException(httpFailure("{\"error\":\"Tiempo de espera agotado\"}"), now);
        assertThat(result.isCommunicationError()).isTrue();
        assertThat(result.isRejected()).isFalse();
        assertThat(result.getCode()).isNull();
    }

    @Test void aLabelWithoutAnExplicitFalseSentFlagDoesNotEstablishThatNothingWasSent() {
        for (String flag : new String[]{"true", "\"false\"", "null"}) {
            String body = "{\"code\":\"SUNAT_CATALOG_UNAVAILABLE\",\"sent_to_sunat\":" + flag + ",\"error\":\"Error\"}";
            assertThat(parser.fromException(httpFailure(body), now).isCommunicationError()).isTrue();
        }
    }

    @Test void ordinarySunatAcceptanceIsUnchanged() {
        var result = parser.parse("{\"data\":{\"respuesta_sunat_codigo\":\"0\",\"respuesta_sunat_descripcion\":\"Aceptado\"}}", now);
        assertThat(result.isAccepted()).isTrue();
        assertThat(result.isRejected()).isFalse();
        assertThat(result.isRetryable()).isFalse();
        assertThat(result.getCode()).isEqualTo("0");
    }

    private HttpServerErrorException httpFailure(String body) {
        return HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error",
                HttpHeaders.EMPTY, body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }
}
