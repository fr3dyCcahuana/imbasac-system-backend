package com.paulfernandosr.possystembackend.countersale.application;

import com.paulfernandosr.possystembackend.common.infrastructure.documentseries.*;
import com.paulfernandosr.possystembackend.countersale.domain.port.input.GetCounterSaleUseCase;
import com.paulfernandosr.possystembackend.countersale.infrastructure.adapter.input.dto.*;
import com.paulfernandosr.possystembackend.customer.domain.*;
import com.paulfernandosr.possystembackend.customer.domain.port.output.CustomerRepository;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CounterSaleSunatCombinationComposerTest {
    private final GetCounterSaleUseCase source = mock(GetCounterSaleUseCase.class);
    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final CounterSaleSunatCombinationComposer composer;

    CounterSaleSunatCombinationComposerTest() {
        var properties = new DocumentSeriesProperties();
        for (String doc : List.of("BOLETA", "FACTURA")) {
            var config = new DocumentSeriesProperties.DocumentConfig();
            config.setDefaultSeries(doc.equals("BOLETA") ? "B003" : "F003");
            properties.getDocuments().put(doc, config);
        }
        composer = new CounterSaleSunatCombinationComposer(source, new DocumentSeriesPolicy(properties), customers);
    }
    private void amount(String amount) {
        when(source.getById(1L)).thenReturn(CounterSaleDetailResponse.builder()
                .counterSaleId(1L).status("EMITIDA").taxStatus("GRAVADA").igvIncluded(true).igvRate(new BigDecimal("18"))
                .total(new BigDecimal(amount)).currency("PEN")
                .items(List.of(CounterSaleItemResponse.builder().counterSaleItemId(2L).lineKind("VENDIDO")
                        .quantity(BigDecimal.ONE).unitPrice(new BigDecimal(amount)).build())).build());
    }
    @Test void genericBoletaRemainsDefaultAndKeepsTheGenericLimit() {
        amount("701");
        var result = composer.compose(1L, null);
        assertThat(result.getDocType()).isEqualTo("BOLETA");
        assertThat(result.getCustomerName()).isEqualTo("VENTA DIARIA");
        assertThat(result.getSeries()).isEqualTo("B003");
        assertThat(result.getCanEmit()).isFalse();
        amount("118");
        assertThat(composer.compose(1L, null).getTotals().getTotal()).isEqualByComparingTo("118");
    }
    @Test void identifiedRucAllowsFacturaWithItsOwnSeriesAndAddress() {
        amount("1000");
        when(customers.findById(20L)).thenReturn(Optional.of(Customer.builder().id(20L).enabled(true).documentType(DocumentType.RUC)
                .documentNumber("20123456789").legalName("Cliente")
                .addresses(List.of(CustomerAddress.builder().id(31L).enabled(true).fiscal(true).address("Calle 100").build())).build()));
        var result = composer.compose(1L, CounterSaleSunatCombinationRequest.builder().customerMode("CLIENTE").docType("FACTURA")
                .customerId(20L).customerAddressId(31L).build());
        assertThat(result.getCanEmit()).isTrue();
        assertThat(result.getDocType()).isEqualTo("FACTURA");
        assertThat(result.getSeries()).isEqualTo("F003");
        assertThat(result.getCustomerAddress()).isEqualTo("Calle 100");
        assertThat(composer.toValidationResponse(result).getCustomer().getDocTypeCode()).isEqualTo("6");
    }
    @Test void facturaRejectsDniAndAddressFromAnotherCustomer() {
        amount("100");
        when(customers.findById(20L)).thenReturn(Optional.of(Customer.builder().id(20L).enabled(true).documentType(DocumentType.DNI).documentNumber("12345678").build()));
        assertThatThrownBy(() -> composer.compose(1L, CounterSaleSunatCombinationRequest.builder().customerMode("CLIENTE").docType("FACTURA").customerId(20L).build()))
                .hasMessageContaining("RUC");
        assertThatThrownBy(() -> composer.compose(1L, CounterSaleSunatCombinationRequest.builder().customerMode("CLIENTE").customerId(20L).customerAddressId(99L).build()))
                .hasMessageContaining("dirección");
    }
}
