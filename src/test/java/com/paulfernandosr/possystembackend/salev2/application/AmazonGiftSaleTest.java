package com.paulfernandosr.possystembackend.salev2.application;

import com.paulfernandosr.possystembackend.salev2.domain.model.*;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.*;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2CreateRequest;
import com.paulfernandosr.possystembackend.user.domain.User;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Answers;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AmazonGiftSaleTest {
    @ParameterizedTest
    @CsvSource({"FACTURA,false,NO_GRAVADA,0,170101,CONTADO","BOLETA,false,NO_GRAVADA,0,170101,CONTADO",
                "FACTURA,true,NO_GRAVADA,100,170101,CONTADO","BOLETA,true,NO_GRAVADA,100,170101,CONTADO",
                "FACTURA,true,GRAVADA,118,170101,CONTADO","BOLETA,true,GRAVADA,118,170101,CONTADO",
                "FACTURA,false,NO_GRAVADA,0,210308,CONTADO","BOLETA,false,NO_GRAVADA,0,210308,CONTADO",
                "FACTURA,true,NO_GRAVADA,100,210308,CONTADO","BOLETA,true,NO_GRAVADA,100,210308,CONTADO",
                "FACTURA,true,NO_GRAVADA,100,210308,CREDITO","BOLETA,true,NO_GRAVADA,100,210308,CREDITO",
                "FACTURA,true,GRAVADA,118,170101,CREDITO","BOLETA,true,GRAVADA,118,170101,CREDITO"})
    void preservesStockAndChargesOnlySoldItems(DocType doc, boolean mixed, TaxStatus tax, String expectedTotal, String deliveryUbigeo, PaymentType paymentType) throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "seller",null,List.of(new SimpleGrantedAuthority("MANAGE_SALES"))));
        try {
            Map<Class<?>,Object> dependencies = new HashMap<>();
            var constructor = CreateSaleV2Service.class.getDeclaredConstructors()[0];
            Object[] args = Arrays.stream(constructor.getParameterTypes()).map(type -> dependencies.computeIfAbsent(type,
                t -> t == FiscalGiftPolicy.class ? new FiscalGiftPolicy(true, true, code -> java.util.Set.of("170101", "250101", "210308").contains(code)) : mock(t, call -> {
                    if (List.of("insertSale","insertSaleItem").contains(call.getMethod().getName())) return 100L;
                    return Answers.RETURNS_DEFAULTS.answer(call);
                }))).toArray();
            var service = (CreateSaleV2Service)constructor.newInstance(args);
            var user = mock(User.class); when(user.getId()).thenReturn(7L); when(user.requiresCashSession()).thenReturn(true);
            when(((UserRepository)dependencies.get(UserRepository.class)).findByUsername("seller")).thenReturn(Optional.of(user));
            when(((SaleSessionControlRepository)dependencies.get(SaleSessionControlRepository.class)).findOpenByUserId(7L))
                .thenReturn(OpenSaleSession.builder().id(12L).stationId(1L).build());
            var series = (DocumentSeriesRepository)dependencies.get(DocumentSeriesRepository.class);
            when(series.lockSeries(anyString(),anyString())).thenReturn(LockedDocumentSeries.builder().id(1L).nextNumber(11L).build());
            var seriesPolicy = (com.paulfernandosr.possystembackend.common.infrastructure.documentseries.DocumentSeriesPolicy)
                dependencies.get(com.paulfernandosr.possystembackend.common.infrastructure.documentseries.DocumentSeriesPolicy.class);
            when(seriesPolicy.requireAllowed(anyString(),anyString(),any())).thenAnswer(call -> call.getArgument(1));
            var products = (ProductSnapshotRepository)dependencies.get(ProductSnapshotRepository.class);
            for (long id : List.of(10L,20L)) when(products.findSnapshotById(id)).thenReturn(ProductSnapshot.builder().id(id)
                .sku("P"+id).name("Producto").priceA(new BigDecimal("100")).giftAllowed(true)
                .facturableSunat(true).affectsStock(true).manageBySerial(false).build());
            var stocks = (ProductStockRepository)dependencies.get(ProductStockRepository.class);
            when(stocks.decreaseOnHandOrFail(anyLong(),any())).thenReturn(StockMovementBalance.builder()
                .quantityOnHand(new BigDecimal("8")).averageCost(BigDecimal.TEN).build());
            var ctx = FiscalGiftContext.builder().affectationCode(tax == TaxStatus.GRAVADA ? "31" : "21")
                .amazonConfirmed(true).deliveryUbigeo(deliveryUbigeo).deliveryAddress("Av. Tambopata 854").build();
            List<SaleV2CreateRequest.Item> items = new ArrayList<>();
            items.add(SaleV2CreateRequest.Item.builder().productId(10L).quantity(new BigDecimal("2"))
                .lineKind(LineKind.OBSEQUIO).giftReason("Entrega").giftReferenceUnitValue(new BigDecimal("50")).build());
            if (mixed) items.add(SaleV2CreateRequest.Item.builder().productId(20L).quantity(BigDecimal.ONE)
                .lineKind(LineKind.VENDIDO).unitPriceOverride(new BigDecimal("100")).build());
            var request = SaleV2CreateRequest.builder().stationId(1L).docType(doc).series(doc==DocType.FACTURA?"F001":"B001")
                .issueDate(LocalDate.of(2026,11,28)).currency("PEN").priceList(PriceList.A).taxStatus(tax)
                .igvRate(new BigDecimal("18")).paymentType(paymentType).creditDays(paymentType==PaymentType.CREDITO?15:null).customerId(80L)
                .customerDocType("RUC").customerDocNumber("20123456789").customerName("Cliente")
                .giftContext(ctx).items(items).payment(mixed && paymentType==PaymentType.CONTADO ? SaleV2CreateRequest.Payment.builder().method(PaymentMethod.EFECTIVO).build() : null).build();
            var result = service.create(request,"seller");
            assertThat(result.getTotal()).isEqualByComparingTo(expectedTotal);
            if (paymentType==PaymentType.CONTADO) assertThat(result.getAccountsReceivableId()).isNull();
            verify(stocks,times(1)).decreaseOnHandOrFail(10L,new BigDecimal("2"));
            var sales=(SaleV2Repository)dependencies.get(SaleV2Repository.class);
            verify(sales).setFiscalGiftReference(100L,new BigDecimal("50"),tax==TaxStatus.GRAVADA?"31":"21");
            verify(sales).saveGiftContext(100L,ctx);
            var payments=(SalePaymentRepository)dependencies.get(SalePaymentRepository.class);
            var cash=(SaleSessionAccumulatorRepository)dependencies.get(SaleSessionAccumulatorRepository.class);
            if (mixed) verify(stocks).decreaseOnHandOrFail(20L,BigDecimal.ONE);
            if (mixed && paymentType==PaymentType.CONTADO) {
                verify(stocks,times(1)).decreaseOnHandOrFail(20L,BigDecimal.ONE);
                verify(payments).insert(eq(100L),eq("EFECTIVO"),argThat(v -> v.compareTo(new BigDecimal(expectedTotal))==0));
                verify(cash).addSaleIncomeAndDiscount(eq(12L),argThat(v -> v.compareTo(new BigDecimal(expectedTotal))==0),any());
            } else { verifyNoInteractions(payments,cash); }
            if (paymentType==PaymentType.CONTADO) verifyNoInteractions(dependencies.get(AccountsReceivableRepository.class),dependencies.get(CustomerAccountRepository.class));
            else verify((AccountsReceivableRepository)dependencies.get(AccountsReceivableRepository.class)).insert(eq(100L),eq(80L),any(),any(),argThat(v -> v.compareTo(new BigDecimal(expectedTotal))==0),eq(BigDecimal.ZERO),argThat(v -> v.compareTo(new BigDecimal(expectedTotal))==0),anyString());
            verify(series,times(1)).incrementNextNumber(1L);
        } finally { SecurityContextHolder.clearContext(); }
    }
}
