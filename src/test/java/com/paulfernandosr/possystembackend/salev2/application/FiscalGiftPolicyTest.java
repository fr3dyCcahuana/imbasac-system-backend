package com.paulfernandosr.possystembackend.salev2.application;

import com.paulfernandosr.possystembackend.salev2.domain.exception.InvalidSaleV2Exception;
import com.paulfernandosr.possystembackend.salev2.domain.model.PaymentType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.math.BigDecimal;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class FiscalGiftPolicyTest {
    @AfterEach void cleanup() { SecurityContextHolder.clearContext(); }
    @Test void usesTheExistingSalesModulePermission() {
        var policy = new FiscalGiftPolicy(true);
        assertThat(policy.isEnabled()).isFalse();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "test", null, List.of(new SimpleGrantedAuthority("MANAGE_SALES"))));
        assertThat(policy.isEnabled()).isTrue();
        assertThat(new FiscalGiftPolicy(false).isEnabled()).isFalse();
        policy.validateLine(true,true,true,false,"Bonificación por venta",BigDecimal.ONE);
        assertThatThrownBy(() -> policy.validateLine(false,true,true,false,"Motivo",BigDecimal.ONE))
                .isInstanceOf(InvalidSaleV2Exception.class);
        assertThatThrownBy(() -> policy.validateLine(true,true,true,true,"Motivo",BigDecimal.ONE))
                .isInstanceOf(InvalidSaleV2Exception.class);
    }
    @Test void aHistoryOnlyUserCannotRegisterFiscalGifts() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "test", null, List.of(new SimpleGrantedAuthority("MANAGE_SALES_LIST"))));
        var policy = new FiscalGiftPolicy(true);
        assertThat(policy.isEnabled()).isFalse();
        assertThatThrownBy(() -> policy.validateLine(true,true,true,false,"Bonificación por venta",BigDecimal.ONE))
                .isInstanceOf(InvalidSaleV2Exception.class)
                .hasMessageContaining("módulo de ventas");
    }
    @Test void preventsCreditAndRoundedZeroReferenceBase() {
        assertThatThrownBy(() -> FiscalGiftPolicy.requireMixedCashSale(PaymentType.CREDITO, BigDecimal.TEN))
                .isInstanceOf(InvalidSaleV2Exception.class);
        assertThatThrownBy(() -> FiscalGiftPolicy.requireValidQuantityAndBase(new BigDecimal("0.01"),new BigDecimal("0.000001")))
                .isInstanceOf(InvalidSaleV2Exception.class);
        FiscalGiftPolicy.requireValidQuantityAndBase(new BigDecimal("3"), new BigDecimal("3.333333"));
    }

    private void salesPermission() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "seller", null, List.of(new SimpleGrantedAuthority("MANAGE_SALES"))));
    }
    private com.paulfernandosr.possystembackend.salev2.domain.model.FiscalGiftContext context() {
        return com.paulfernandosr.possystembackend.salev2.domain.model.FiscalGiftContext.builder()
                .affectationCode("21").amazonConfirmed(true).deliveryUbigeo("170101")
                .deliveryAddress("Av. Tambopata 854, Puerto Maldonado").build();
    }
    @Test void validatesExonerationCompanyScopeConfirmationAndKnownDestination() {
        salesPermission();
        var policy = new FiscalGiftPolicy(true, true, code -> java.util.Set.of("170101", "210308", "150101").contains(code));
        assertThat(policy.validateContext(context(), com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).isEqualTo("21");
        var declaration = context(); declaration.setAmazonConfirmed(false);
        assertThatThrownBy(() -> policy.validateContext(declaration, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).hasMessageContaining("Confirma");
        declaration.setAmazonConfirmed(true); declaration.setDeliveryUbigeo("150101");
        assertThat(policy.validateContext(declaration, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).isEqualTo("21");
        declaration.setDeliveryUbigeo("170199");
        assertThatThrownBy(() -> policy.validateContext(declaration, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).hasMessageContaining("no existe");
        assertThatThrownBy(() -> new FiscalGiftPolicy(true, false).validateContext(context(), com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).hasMessageContaining("empresa");
        assertThatThrownBy(() -> policy.validateContext(context(), com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.GRAVADA, true)).hasMessageContaining("No gravada");
    }
    @Test void acceptsOperatorConfirmedOllacheaWithoutASeparateFiscalDistrictList() {
        salesPermission();
        var policy = new FiscalGiftPolicy(true, true, code -> code.equals("210308"));
        var declaration = context(); declaration.setDeliveryUbigeo(" 210308 ");
        assertThat(policy.validateContext(declaration, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).isEqualTo("21");
        assertThat(declaration.getDeliveryUbigeo()).isEqualTo("210308");
        declaration.setAmazonConfirmed(false);
        assertThatThrownBy(() -> policy.validateContext(declaration, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).hasMessageContaining("Confirma");
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "2103", "2103089", "2103A8", "210300", "000000"})
    void stillRejectsMalformedAndNonDistrictUbigeos(String ubigeo) {
        salesPermission();
        var policy = new FiscalGiftPolicy(true, true, code -> true);
        var declaration = context(); declaration.setDeliveryUbigeo(ubigeo);
        assertThatThrownBy(() -> policy.validateContext(declaration, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).hasMessageContaining("distrito");
    }
    @Test void stillRequiresARealAddressAndKnownDistrict() {
        salesPermission();
        var policy = new FiscalGiftPolicy(true, true, code -> code.equals("210308"));
        var declaration = context(); declaration.setDeliveryUbigeo("210308"); declaration.setDeliveryAddress(" ");
        assertThatThrownBy(() -> policy.validateContext(declaration, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).hasMessageContaining("dirección");
        declaration.setDeliveryAddress("Dirección real de entrega"); declaration.setDeliveryUbigeo("999999");
        assertThatThrownBy(() -> policy.validateContext(declaration, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA, true)).hasMessageContaining("no existe");
    }
    @Test void allowsOnly21ToHaveZeroPayableAndKeepsLegacy31() {
        FiscalGiftPolicy.validateDocument("21", PaymentType.CONTADO, BigDecimal.ZERO, false);
        assertThatThrownBy(() -> FiscalGiftPolicy.validateDocument("31", PaymentType.CONTADO, BigDecimal.ZERO, false)).hasMessageContaining("mayor a cero");
        assertThatThrownBy(() -> FiscalGiftPolicy.validateDocument("21", PaymentType.CREDITO, BigDecimal.ZERO, false)).hasMessageContaining("Contado");
        assertThat(new FiscalGiftPolicy(true).validateContext(null, com.paulfernandosr.possystembackend.salev2.domain.model.TaxStatus.NO_GRAVADA,true)).isEqualTo("31");
        assertThat(com.paulfernandosr.possystembackend.salev2.domain.model.FiscalGiftContext.fromJson(context().toJson())).isEqualTo(context());
    }
}
