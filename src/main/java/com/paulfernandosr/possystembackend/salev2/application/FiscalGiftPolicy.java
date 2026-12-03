package com.paulfernandosr.possystembackend.salev2.application;

import com.paulfernandosr.possystembackend.salev2.domain.exception.InvalidSaleV2Exception;
import com.paulfernandosr.possystembackend.salev2.domain.model.PaymentType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.security.core.context.SecurityContextHolder;

import com.paulfernandosr.possystembackend.salev2.domain.model.FiscalGiftContext;
import com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus;
import org.springframework.beans.factory.annotation.Autowired;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Valida la entrega gratuita y conserva las bonificaciones existentes. */
@Component
public class FiscalGiftPolicy {
    public static final String BONIFICATION_CODE = "31";
    private static final BigDecimal MAX_REFERENCE = new BigDecimal("1000000000000");

    private final boolean enabled;

    public static final String AMAZON_EXEMPT_CODE = "21";
    private final boolean amazonEnabled;
    private final com.paulfernandosr.possystembackend.salev2.domain.port.output.FiscalGiftLocationRepository locations;

    public FiscalGiftPolicy(boolean enabled) { this(enabled, false); }

    public FiscalGiftPolicy(boolean enabled, boolean amazonEnabled) {
        this(enabled, amazonEnabled, code -> true);
    }

    @Autowired
    public FiscalGiftPolicy(@Value("${imbasac.sales.fiscal-gifts.enabled:false}") boolean enabled,
            @Value("${imbasac.sales.fiscal-gifts.amazon-exemption-enabled:false}") boolean amazonEnabled,
            com.paulfernandosr.possystembackend.salev2.domain.port.output.FiscalGiftLocationRepository locations) {
        this.enabled = enabled;
        this.amazonEnabled = amazonEnabled;
        this.locations = locations;
    }

    public boolean isAmazonEnabled() { return isEnabled() && amazonEnabled; }

    public String validateContext(FiscalGiftContext context, TaxStatus taxStatus, boolean hasGifts) {
        if (!hasGifts) {
            if (context != null) throw new InvalidSaleV2Exception("Retira la declaración de obsequios cuando no hay productos gratuitos.");
            return null;
        }
        // Los documentos anteriores mantienen su clasificación 31.
        if (context == null) return BONIFICATION_CODE;
        if (BONIFICATION_CODE.equals(context.getAffectationCode())) {
            if (taxStatus != TaxStatus.GRAVADA) throw new InvalidSaleV2Exception("La condición tributaria cambió. Revisa la entrega exonerada de Amazonía antes de guardar.");
            return BONIFICATION_CODE;
        }
        if (!AMAZON_EXEMPT_CODE.equals(context.getAffectationCode())) {
            throw new InvalidSaleV2Exception("El tratamiento del obsequio no está disponible. Recarga la página.");
        }
        if (!isAmazonEnabled()) throw new InvalidSaleV2Exception("La exoneración de Amazonía para obsequios no está habilitada para la empresa. Consulta al administrador.");
        if (taxStatus != TaxStatus.NO_GRAVADA) throw new InvalidSaleV2Exception("Selecciona No gravada para una transferencia gratuita exonerada de Amazonía.");
        if (!Boolean.TRUE.equals(context.getAmazonConfirmed())) throw new InvalidSaleV2Exception("Confirma que la entrega y el consumo íntegro de los obsequios se realizan en Amazonía.");
        String ubigeo = context.getDeliveryUbigeo() == null ? "" : context.getDeliveryUbigeo().trim();
        // La procedencia del beneficio la confirma el operador. El catálogo valida
        // la identidad del distrito, no su calificación tributaria.
        if (!ubigeo.matches("[0-9]{6}") || ubigeo.endsWith("00")) {
            throw new InvalidSaleV2Exception("Selecciona el distrito real de entrega. Su ubigeo debe tener seis dígitos y no terminar en 00.");
        }
        if (!locations.isKnownDistrict(ubigeo)) throw new InvalidSaleV2Exception("El ubigeo de entrega no existe en el catálogo. Selecciona un distrito válido.");
        String address = context.getDeliveryAddress() == null ? "" : context.getDeliveryAddress().trim();
        if (address.length() < 5 || address.length() > 500) throw new InvalidSaleV2Exception("Completa la dirección real de entrega de los obsequios (5 a 500 caracteres).");
        context.setDeliveryUbigeo(ubigeo);
        context.setDeliveryAddress(address);
        return AMAZON_EXEMPT_CODE;
    }

    public static void validateDocument(String code, PaymentType paymentType, BigDecimal total, boolean hasPaidGoods) {
        if (paymentType == null) throw new InvalidSaleV2Exception("Selecciona Contado o Crédito.");
        if (paymentType == PaymentType.CREDITO && (total == null || total.signum() <= 0)) throw new InvalidSaleV2Exception("Una entrega sin cobro no genera crédito. Selecciona Sin cobro / Contado.");
        if (BONIFICATION_CODE.equals(code)) {
            requireMixedSale(paymentType, total);
            if (!hasPaidGoods) throw new InvalidSaleV2Exception("Agrega un bien facturable con importe a cobrar para justificar la bonificación.");
        } else if (!AMAZON_EXEMPT_CODE.equals(code)) throw new InvalidSaleV2Exception("El tratamiento fiscal del obsequio no es válido.");
    }

    public boolean isEnabled() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return enabled && auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> "MANAGE_SALES".equals(a.getAuthority()));
    }

    public void validateLine(Boolean giftAllowed, Boolean facturableSunat, Boolean affectsStock, Boolean serial,
                             String reason, BigDecimal referenceUnitValue) {
        if (!isEnabled()) {
            throw new InvalidSaleV2Exception("Revisa que las bonificaciones estén habilitadas y que tu cuenta tenga acceso al módulo de ventas.");
        }
        if (!Boolean.TRUE.equals(giftAllowed) || !Boolean.TRUE.equals(facturableSunat)) {
            throw new InvalidSaleV2Exception("El producto debe tener habilitados Permite obsequio y Facturable SUNAT.");
        }
        if (!Boolean.TRUE.equals(affectsStock) || Boolean.TRUE.equals(serial)) {
            throw new InvalidSaleV2Exception("El piloto admite únicamente obsequios de almacén sin serie.");
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > 200) {
            throw new InvalidSaleV2Exception("Ingresa el motivo de la bonificación, de 1 a 200 caracteres.");
        }
        requireValidReferenceValue(referenceUnitValue);
    }

    public static void requireValidReferenceValue(BigDecimal value) {
        if (value == null || value.signum() <= 0 || value.compareTo(MAX_REFERENCE) >= 0
                || value.stripTrailingZeros().scale() > 6) {
            throw new InvalidSaleV2Exception(
                    "Ingresa un valor referencial unitario positivo, antes de impuestos y con hasta 6 decimales.");
        }
    }

    public static void requireValidQuantityAndBase(BigDecimal quantity, BigDecimal referenceUnitValue) {
        if (quantity == null || quantity.signum() <= 0 || quantity.compareTo(MAX_REFERENCE) >= 0
                || quantity.stripTrailingZeros().scale() > 2) {
            throw new InvalidSaleV2Exception("La cantidad de la bonificación debe ser positiva y tener hasta 2 decimales.");
        }
        BigDecimal base = quantity.multiply(referenceUnitValue).setScale(2, RoundingMode.HALF_UP);
        if (base.signum() <= 0 || base.compareTo(MAX_REFERENCE) >= 0) {
            throw new InvalidSaleV2Exception("La cantidad por el valor referencial debe dar una base entre 0.01 y 999999999999.99.");
        }
    }

    public static void requireMixedSale(PaymentType paymentType, BigDecimal total) {
        if (paymentType == null) throw new InvalidSaleV2Exception("Selecciona Contado o Crédito para la bonificación.");
        if (total == null || total.setScale(2, RoundingMode.HALF_UP).signum() <= 0) {
            throw new InvalidSaleV2Exception("La bonificación debe acompañar una venta con un total a cobrar mayor a cero.");
        }
    }
}
