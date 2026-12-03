package com.paulfernandosr.possystembackend.salev2.application;

import com.paulfernandosr.possystembackend.salev2.domain.model.*;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.*;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2CreateRequest;
import com.paulfernandosr.possystembackend.stockreservation.domain.port.output.ProductStockReservationRepository;
import com.paulfernandosr.possystembackend.user.domain.User;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Answers;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NormalSaleCompatibilityTest {
    @ParameterizedTest
    @CsvSource({
        "FACTURA,GRAVADA,false,CONTADO,0,200,36,236,false,false",
        "BOLETA,GRAVADA,true,CONTADO,0,169.4915,30.5085,200,false,false",
        "FACTURA,NO_GRAVADA,false,CONTADO,0,200,0,200,false,false",
        "BOLETA,NO_GRAVADA,false,CREDITO,0,200,0,200,false,false",
        "FACTURA,GRAVADA,false,CREDITO,0,200,36,236,false,false",
        "SIMPLE,NO_GRAVADA,false,CONTADO,10,180,0,180,false,false",
        "FACTURA,GRAVADA,false,CONTADO,0,200,36,236,true,false",
        "SIMPLE,NO_GRAVADA,false,CONTADO,0,0,0,0,true,true"
    })
    void keepsOrdinaryTotalsStockAndPaymentWithFiscalGiftsUnavailable(
            DocType doc, TaxStatus tax, boolean included, PaymentType payment, String discount,
            String base, String igv, String total, boolean fromProforma, boolean legacyGift) throws Exception {
        Map<Class<?>, Object> dependencies = new HashMap<>();
        var constructor = CreateSaleV2Service.class.getDeclaredConstructors()[0];
        Object[] args = Arrays.stream(constructor.getParameterTypes()).map(type -> dependencies.computeIfAbsent(type,
                t -> mock(t, invocation -> {
                    if (List.of("updateSourceProformaId", "markAsConverted").contains(invocation.getMethod().getName())) return 1;
                    if (List.of("insertSale", "insertSaleItem").contains(invocation.getMethod().getName())) return 100L;
                    return Answers.RETURNS_DEFAULTS.answer(invocation);
                }))).toArray();
        var service = (CreateSaleV2Service)constructor.newInstance(args);
        var user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        when(((UserRepository)dependencies.get(UserRepository.class)).findByUsername("seller")).thenReturn(Optional.of(user));
        var series = (DocumentSeriesRepository)dependencies.get(DocumentSeriesRepository.class);
        when(series.lockSeries(anyString(), anyString())).thenReturn(
                LockedDocumentSeries.builder().id(1L).nextNumber(11L).build());
        var seriesPolicy = (com.paulfernandosr.possystembackend.common.infrastructure.documentseries.DocumentSeriesPolicy)dependencies
                .get(com.paulfernandosr.possystembackend.common.infrastructure.documentseries.DocumentSeriesPolicy.class);
        when(seriesPolicy.requireAllowed(anyString(), anyString(), any())).thenAnswer(call -> call.getArgument(1));
        when(seriesPolicy.normalizeSeries(anyString(), any())).thenAnswer(call -> call.getArgument(0));
        var products = (ProductSnapshotRepository)dependencies.get(ProductSnapshotRepository.class);
        when(products.findSnapshotById(10L)).thenReturn(ProductSnapshot.builder().id(10L).sku("SKU10").name("Producto")
                .priceA(new BigDecimal("100")).facturableSunat(true).affectsStock(true).manageBySerial(false)
                .giftAllowed(legacyGift).build());
        var stocks = (ProductStockRepository)dependencies.get(ProductStockRepository.class);
        when(stocks.decreaseOnHandOrFail(eq(10L), any())).thenReturn(
                StockMovementBalance.builder().quantityOnHand(new BigDecimal("8")).averageCost(BigDecimal.TEN).build());
        var request = SaleV2CreateRequest.builder().docType(doc).series(doc == DocType.FACTURA ? "F001" : "B001")
                .priceList(PriceList.A).issueDate(LocalDate.of(2026,11,27)).taxStatus(tax)
                .igvRate(new BigDecimal("18")).igvIncluded(included).paymentType(payment).creditDays(30)
                .customerId(80L).customerDocType("RUC").customerDocNumber("20123456789").customerName("Cliente")
                .payment(SaleV2CreateRequest.Payment.builder().method(PaymentMethod.EFECTIVO).build())
                .items(List.of(SaleV2CreateRequest.Item.builder().productId(10L).quantity(new BigDecimal("2"))
                        .discountPercent(new BigDecimal(discount)).unitPriceOverride(new BigDecimal("100")).build())).build();
        if (fromProforma) {
            request.setSourceProformaNumber(12L);
            var proformas = (com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaRepository)
                    dependencies.get(com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaRepository.class);
            when(proformas.lockByNumber(12L)).thenReturn(Optional.of(
                    com.paulfernandosr.possystembackend.proformav2.domain.Proforma.builder().id(50L).number(12L)
                            .status(com.paulfernandosr.possystembackend.proformav2.domain.model.ProformaStatus.PENDIENTE).build()));
            var items = (com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaItemRepository)
                    dependencies.get(com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaItemRepository.class);
            when(items.findByProformaId(50L)).thenReturn(List.of(
                    com.paulfernandosr.possystembackend.proformav2.domain.ProformaItem.builder().productId(10L)
                            .quantity(new BigDecimal("2")).facturableSunat(true).affectsStock(true).lineKind(LineKind.VENDIDO).build()));
        }
        if (legacyGift) {
            request.getItems().getFirst().setLineKind(LineKind.OBSEQUIO);
            request.getItems().getFirst().setGiftReason("Obsequio anterior SIMPLE");
        }
        var result = service.create(request, "seller");
        assertThat(result.getSubtotal()).isEqualByComparingTo(base);
        assertThat(result.getIgvAmount()).isEqualByComparingTo(igv);
        assertThat(result.getTotal()).isEqualByComparingTo(total);
        verifyNoInteractions(dependencies.get(FiscalGiftPolicy.class));
        verify((SaleV2Repository)dependencies.get(SaleV2Repository.class), never())
                .setFiscalGiftReference(any(), any(), any());
        verify((ProductStockReservationRepository)dependencies.get(ProductStockReservationRepository.class))
                .prepareStockForSale(argThat(map -> map.size()==1 && map.get(10L).compareTo(new BigDecimal("2"))==0),
                        eq(fromProforma ? 50L : null), isNull(), eq(100L), eq(7L));
        verify(stocks).decreaseOnHandOrFail(10L, new BigDecimal("2"));
        if (payment == PaymentType.CONTADO) {
            verify((SalePaymentRepository)dependencies.get(SalePaymentRepository.class))
                    .insert(eq(100L), eq("EFECTIVO"), argThat(value -> value.compareTo(new BigDecimal(total))==0));
        } else {
            verifyNoInteractions(dependencies.get(SalePaymentRepository.class));
        }
        verify(series).incrementNextNumber(1L);
    }
}
