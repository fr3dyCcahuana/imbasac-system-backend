package com.paulfernandosr.possystembackend.salev2.domain.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.*;

/** Declaración histórica del operador; no se obtiene de la IP ni del domicilio fiscal. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FiscalGiftContext {
    private String affectationCode;
    private Boolean amazonConfirmed;
    private String deliveryUbigeo;
    private String deliveryAddress;

    public String toJson() {
        try { return new ObjectMapper().writeValueAsString(this); }
        catch (Exception e) { throw new IllegalStateException("No se pudo guardar el destino de los obsequios.", e); }
    }

    public static FiscalGiftContext fromJson(String json) {
        if (json == null || json.isBlank()) return null;
        try { return new ObjectMapper().readValue(json, FiscalGiftContext.class); }
        catch (Exception e) { throw new IllegalStateException("No se pudo recuperar el destino de los obsequios.", e); }
    }
}
