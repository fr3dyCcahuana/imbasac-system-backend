package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.output;

import com.paulfernandosr.possystembackend.common.infrastructure.sunat.SunatProductCodeValidator;
import com.paulfernandosr.possystembackend.sale.infrastructure.adapter.output.sunat.DocumentRequest;
import com.paulfernandosr.possystembackend.sale.infrastructure.adapter.output.sunat.SunatProps;
import com.paulfernandosr.possystembackend.salev2.domain.exception.InvalidSaleV2Exception;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.SaleV2SunatRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SaleV2SunatMapperTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"FACTURA,21", "BOLETA,21", "FACTURA,31", "BOLETA,31"})
    void creditMapsOneDueDateAndOnlyPayableGoods(String docType, String code) throws Exception {
        var sale = sale();
        sale.setDocType(docType); sale.setPaymentType("CREDITO");
        sale.setDueDate(LocalDate.of(2026, 8, 15));
        if (code.equals("21")) {
            sale.setTaxStatus("NO_GRAVADA"); sale.setIgvAmount(BigDecimal.ZERO);
            sale.setTotal(new BigDecimal("100.00"));
        }
        var gift = item("25101801"); gift.setLineKind("OBSEQUIO");
        gift.setRevenueTotal(BigDecimal.ZERO); gift.setGiftAffectationCode(code);
        gift.setGiftReferenceUnitValue(new BigDecimal("30.123456"));
        var request = SaleV2SunatMapper.map(props(), sale, List.of(item("25101801"), gift));
        assertThat(request.getSale().getPaymentMethodId()).isEqualTo("2");
        assertThat(request.getSale().getDueDate()).isEqualTo("2026-08-15");
        assertThat(request.getInstallments()).hasSize(1);
        assertThat(request.getInstallments().iterator().next().getAmount())
                .isEqualTo(code.equals("21") ? "100.00" : "118.00");
        var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(request);
        assertThat(json.path("cuotas").get(0).path("fecha_cuota").asText()).isEqualTo("2026-08-15");
        assertThat(json.path("items").get(1).path("precio_base").asText()).isEqualTo("0.000000");
        assertThat(json.path("items").get(1).path("valor_referencial_unitario").asText()).isEqualTo("30.123456");
    }

    @Test void creditWithoutValidDueDateStopsBeforePhpAndCashHasNoInstallments() {
        var sale = sale(); sale.setPaymentType("CREDITO");
        assertThatThrownBy(() -> SaleV2SunatMapper.map(props(), sale, List.of(item("25101801"))))
                .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("vencimiento");
        sale.setDueDate(sale.getIssueDate());
        assertThatThrownBy(() -> SaleV2SunatMapper.map(props(), sale, List.of(item("25101801"))))
                .isInstanceOf(InvalidSaleV2Exception.class);
        sale.setPaymentType("CONTADO");
        var cash = SaleV2SunatMapper.map(props(), sale, List.of(item("25101801")));
        assertThat(cash.getSale().getPaymentMethodId()).isEqualTo("1");
        assertThat(cash.getInstallments()).isNull();
    }

    @Test
    void usesConfiguredSunatProductCodeWhenItExistsInCatalog25() {
        DocumentRequest request = SaleV2SunatMapper.map(
                props(),
                sale(),
                List.of(item("25101801"))
        );

        DocumentRequest.Item mapped = request.getItems().iterator().next();
        assertThat(mapped.getSunatCode()).isEqualTo("25101801");
        assertThat(mapped.getProductCode()).isEqualTo("SKU-1");
    }

    @Test
    void rejectsConfiguredSunatProductCodeWithInvalidFormatBeforeSendingToSunat() {
        assertThatThrownBy(() -> SaleV2SunatMapper.map(
                props(),
                sale(),
                List.of(item("ABC"))
        ))
                .isInstanceOf(InvalidSaleV2Exception.class)
                .hasMessageContaining("Codigo Producto SUNAT");
    }

    @Test
    void catalog25ValidationRejectsOldGenericFallback() {
        assertThat(SunatProductCodeValidator.isValid("25101801")).isTrue();
        assertThat(SunatProductCodeValidator.isValid("01010101")).isFalse();
    }

    @Test
    void mapsGiftWithReferenceAndZeroChargeWithoutIncreasingPayable() {
        var sale = sale();
        sale.setPaymentType("CONTADO");
        var gift = item("25101801");
        gift.setLineKind("OBSEQUIO");
        gift.setRevenueTotal(BigDecimal.ZERO);
        gift.setGiftReferenceUnitValue(new BigDecimal("3.333333"));
        gift.setGiftAffectationCode("31");
        var request = SaleV2SunatMapper.map(props(), sale, List.of(item("25101801"), gift));
        var mapped = request.getItems().stream().skip(1).findFirst().orElseThrow();
        assertThat(mapped.getBasePrice()).isEqualTo("0.000000");
        assertThat(mapped.getGiftReferenceUnitValue()).isEqualTo("3.333333");
        assertThat(mapped.getIgvTypeCode()).isEqualTo("31");
        assertThat(request.getSale().getTotalTaxed()).isEqualTo("100.00");
        assertThat(request.getSale().getTotalIgv()).isEqualTo("18.00");
    }

    @Test
    void rejectsGiftWithoutReferenceBeforeCallingPhp() {
        var sale = sale();
        sale.setPaymentType("CONTADO");
        var gift = item("25101801");
        gift.setLineKind("OBSEQUIO");
        gift.setGiftAffectationCode("31");
        gift.setRevenueTotal(BigDecimal.ZERO);
        assertThatThrownBy(() -> SaleV2SunatMapper.map(props(), sale, List.of(item("25101801"), gift)))
                .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("referencial");
    }

    private static SunatProps props() {
        SunatProps props = new SunatProps();
        props.setMode("0");
        SunatProps.Business business = new SunatProps.Business();
        business.setRuc("20600000000");
        business.setBusinessName("IMBASAC TEST");
        business.setTradeName("IMBASAC");
        business.setTaxAddress("LIMA");
        business.setUbigeo("150101");
        business.setNeighborhood("-");
        business.setDistrict("LIMA");
        business.setProvince("LIMA");
        business.setDepartment("LIMA");
        props.setBusiness(business);
        return props;
    }

    private static SaleV2SunatRepository.LockedSunatSale sale() {
        return SaleV2SunatRepository.LockedSunatSale.builder()
                .saleId(1L)
                .status("EMITIDA")
                .docType("FACTURA")
                .series("F001")
                .number(1L)
                .issueDate(LocalDate.of(2026, 7, 31))
                .createdAt(LocalDateTime.of(2026, 7, 31, 10, 0))
                .currency("PEN")
                .customerDocType("RUC")
                .customerDocNumber("20123456789")
                .customerName("CLIENTE TEST")
                .customerAddress("LIMA")
                .taxStatus("GRAVADA")
                .subtotal(new BigDecimal("100.00"))
                .discountTotal(BigDecimal.ZERO)
                .igvAmount(new BigDecimal("18.00"))
                .total(new BigDecimal("118.00"))
                .build();
    }

    private static SaleV2SunatRepository.SaleItemForSunat item(String sunatProductCode) {
        return SaleV2SunatRepository.SaleItemForSunat.builder()
                .lineNumber(1)
                .productId(10L)
                .sku("SKU-1")
                .description("PRODUCTO TEST")
                .productCategory("ART GENERAL")
                .sunatProductCode(sunatProductCode)
                .quantity(BigDecimal.ONE)
                .revenueTotal(new BigDecimal("100.00"))
                .lineKind("VENDIDO")
                .visibleInDocument(true)
                .build();
    }

    @Test void mapsFreeAndMixedExemptedGiftsForFacturaAndBoleta() {
        for (String type : List.of("FACTURA","BOLETA")) {
            for (boolean mixed : List.of(false,true)) {
                var sale = sale(); sale.setDocType(type); sale.setPaymentType("CONTADO");
                sale.setTaxStatus("NO_GRAVADA"); sale.setIgvAmount(BigDecimal.ZERO);
                sale.setSubtotal(mixed ? new BigDecimal("100") : BigDecimal.ZERO);
                sale.setTotal(mixed ? new BigDecimal("100") : BigDecimal.ZERO);
                var gift = item("25101801"); gift.setLineKind("OBSEQUIO"); gift.setRevenueTotal(BigDecimal.ZERO);
                gift.setGiftReferenceUnitValue(new BigDecimal("3.333333")); gift.setGiftAffectationCode("21");
                var request = SaleV2SunatMapper.map(props(),sale,mixed ? List.of(item("25101801"),gift) : List.of(gift));
                var mapped = request.getItems().stream().filter(i -> i.getIgvTypeCode().equals("21")).findFirst().orElseThrow();
                assertThat(mapped.getBasePrice()).isEqualTo("0.000000");
                assertThat(mapped.getGiftReferenceUnitValue()).isEqualTo("3.333333");
                assertThat(request.getSale().getAmazonExemption()).isTrue();
                assertThat(request.getSale().getTotalTaxed()).isEqualTo("0.00");
                assertThat(request.getSale().getTotalIgv()).isEqualTo("0.00");
                assertThat(request.getSale().getTotalExempted()).isEqualTo(mixed ? "100.00" : "0.00");
            }
        }
    }
}
