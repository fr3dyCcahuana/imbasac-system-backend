package com.paulfernandosr.possystembackend.salev2.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paulfernandosr.possystembackend.proformav2.domain.*;
import com.paulfernandosr.possystembackend.proformav2.domain.model.ProformaStatus;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaRepository;
import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaItemRepository;
import com.paulfernandosr.possystembackend.salev2.domain.exception.*;
import com.paulfernandosr.possystembackend.salev2.domain.model.*;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.*;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2CreateRequest;
import com.paulfernandosr.possystembackend.stockreservation.domain.port.output.ProductStockReservationRepository;
import com.paulfernandosr.possystembackend.stockreservation.domain.exception.StockReservationException;
import com.paulfernandosr.possystembackend.user.domain.User;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

class ProformaSaleGiftChangesTest {
    private final Map<Class<?>,Object> dependencies = new HashMap<>();
    private CreateSaleV2Service service;
    private Proforma original;
    private SaleV2CreateRequest request;
    private SaleV2Repository sales;
    private ProductStockRepository stock;
    private ProductStockReservationRepository reservations;
    private List<ProformaItem> originalItems;

    @Test void reopenedLegacyProformaCannotGenerateAnotherSale() {
        when(sales.findBySourceProformaId(50L)).thenReturn(Optional.of(
            new SaleV2Repository.SourceProformaSale(7042L,"F003",1300L,"ANULADA","RECHAZADO")));
        assertThatThrownBy(() -> service.create(request,"seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("F003-1300").hasMessageContaining("Copiar");
        verifyNoInteractions(stock, reservations);
        assertThat(mockingDetails(sales).getInvocations()).noneMatch(call -> call.getMethod().getName().equals("insertSale"));
    }

    @Test void convertedProformaExplainsHowToContinueWithoutAnotherConversion() {
        original.setStatus(ProformaStatus.CONVERTIDA);
        assertThatThrownBy(() -> service.create(request,"seller")).hasMessageContaining("Copiar como nueva proforma");
        verifyNoInteractions(stock, reservations);
    }

    @BeforeEach void setup() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            "seller", null, List.of(new SimpleGrantedAuthority("MANAGE_SALES"))));
        var constructor = CreateSaleV2Service.class.getDeclaredConstructors()[0];
        Object[] args = Arrays.stream(constructor.getParameterTypes()).map(type -> dependencies.computeIfAbsent(type,
            t -> t == FiscalGiftPolicy.class ? new FiscalGiftPolicy(true, true, code -> java.util.Set.of("170101", "250101", "210308").contains(code)) : mock(t, call -> {
                if (List.of("insertSale","insertSaleItem").contains(call.getMethod().getName())) return 100L;
                if (List.of("updateSourceProformaId","markAsConverted").contains(call.getMethod().getName())) return 1;
                return Answers.RETURNS_DEFAULTS.answer(call);
            }))).toArray();
        service = (CreateSaleV2Service)constructor.newInstance(args);
        when(dep(UserRepository.class).findByUsername("seller")).thenReturn(Optional.of(User.builder().id(7L).username("seller").build()));
        var seriesPolicy = dep(com.paulfernandosr.possystembackend.common.infrastructure.documentseries.DocumentSeriesPolicy.class);
        when(seriesPolicy.requireAllowed(anyString(),anyString(),any())).thenAnswer(call -> call.getArgument(1));
        when(dep(DocumentSeriesRepository.class).lockSeries(anyString(),anyString())).thenReturn(
            LockedDocumentSeries.builder().id(1L).nextNumber(11L).build());
        for(long id:List.of(10L,20L,30L,40L)) when(dep(ProductSnapshotRepository.class).findSnapshotById(id)).thenReturn(
            ProductSnapshot.builder().id(id).sku("P"+id).name("Producto "+id).priceA(new BigDecimal("100"))
                .facturableSunat(id!=40L).affectsStock(true).manageBySerial(false).giftAllowed(true).build());
        sales = dep(SaleV2Repository.class); stock = dep(ProductStockRepository.class);
        reservations = dep(ProductStockReservationRepository.class);
        when(stock.decreaseOnHandOrFail(anyLong(),any())).thenReturn(StockMovementBalance.builder()
            .quantityOnHand(BigDecimal.TEN).averageCost(BigDecimal.ONE).build());
        original = Proforma.builder().id(50L).number(3114L).status(ProformaStatus.PENDIENTE)
            .taxStatus("NO_GRAVADA").giftContext(context("21")).build();
        originalItems = new ArrayList<>(List.of(
            ProformaItem.builder().productId(10L).quantity(BigDecimal.ONE).facturableSunat(true).affectsStock(true).lineKind(LineKind.VENDIDO).build(),
            ProformaItem.builder().productId(20L).quantity(BigDecimal.ONE).facturableSunat(true).affectsStock(true).lineKind(LineKind.OBSEQUIO)
                .giftReason("Original").giftReferenceUnitValue(new BigDecimal("50")).build()));
        when(dep(ProformaRepository.class).lockByNumber(3114L)).thenReturn(Optional.of(original));
        when(dep(ProformaItemRepository.class).findByProformaId(50L)).thenAnswer(call -> originalItems);
        request = SaleV2CreateRequest.builder().sourceProformaNumber(3114L).docType(DocType.BOLETA).series("B001")
            .issueDate(LocalDate.of(2026,11,28)).currency("PEN").priceList(PriceList.A).taxStatus(TaxStatus.NO_GRAVADA)
            .taxReason("20").igvRate(new BigDecimal("18")).igvIncluded(false).paymentType(PaymentType.CONTADO)
            .customerDocType("DNI").customerDocNumber("12345678").customerName("Cliente")
            .items(new ArrayList<>(List.of(paid(),gift(20L)))).giftContext(context("21"))
            .payment(SaleV2CreateRequest.Payment.builder().method(PaymentMethod.EFECTIVO).build()).build();
    }
    @AfterEach void cleanup(){ SecurityContextHolder.clearContext(); }
    @SuppressWarnings("unchecked") private <T>T dep(Class<T> type){ return (T)dependencies.get(type); }
    private FiscalGiftContext context(String code){
        return FiscalGiftContext.builder().affectationCode(code).amazonConfirmed(true)
            .deliveryAddress("Av. Tambopata 854").deliveryUbigeo("170101").build();
    }
    private SaleV2CreateRequest.Item paid(){ return SaleV2CreateRequest.Item.builder().productId(10L)
        .quantity(BigDecimal.ONE).unitPriceOverride(new BigDecimal("100")).lineKind(LineKind.VENDIDO).build(); }
    private SaleV2CreateRequest.Item gift(Long id){ return SaleV2CreateRequest.Item.builder().productId(id)
        .quantity(BigDecimal.ONE).unitPriceOverride(BigDecimal.ZERO).lineKind(LineKind.OBSEQUIO)
        .giftReason("Entrega revisada").giftReferenceUnitValue(new BigDecimal("50")).build(); }

    @ParameterizedTest @ValueSource(strings={"ADD","REMOVE","REPLACE","QUANTITY","PAID_QUANTITY","FREE_ONLY","DESTINATION","TAX31"})
    void registersTheFinalOrderInsteadOfForcingTheOriginalProforma(String change) {
        switch(change) {
            case "ADD" -> { originalItems.remove(1); original.setGiftContext(null); }
            case "REMOVE" -> { request.setItems(List.of(paid())); request.setGiftContext(null); }
            case "REPLACE" -> request.setItems(List.of(paid(),gift(30L)));
            case "QUANTITY" -> request.getItems().get(1).setQuantity(new BigDecimal("3"));
            case "PAID_QUANTITY" -> request.getItems().getFirst().setQuantity(new BigDecimal("2"));
            case "FREE_ONLY" -> { request.setItems(List.of(gift(20L))); request.setPayment(null); }
            case "DESTINATION" -> { request.getGiftContext().setDeliveryUbigeo("210308"); request.getGiftContext().setDeliveryAddress("Dirección de entrega en Ollachea"); }
            case "TAX31" -> { request.setTaxStatus(TaxStatus.GRAVADA); request.setTaxReason(null); request.setGiftContext(context("31")); }
        }
        var beforeContext = original.getGiftContext() == null ? null : original.getGiftContext().toJson();
        var expected = new TreeMap<Long,BigDecimal>();
        request.getItems().forEach(i -> expected.merge(i.getProductId(),i.getQuantity(),BigDecimal::add));
        var result = service.create(request,"seller");
        assertThat(result.getTotal()).isEqualByComparingTo(change.equals("FREE_ONLY") ? "0" :
            change.equals("TAX31") ? "118" : change.equals("PAID_QUANTITY") ? "200" : "100");
        verify(reservations).prepareStockForSale(eq(expected),eq(50L),isNull(),eq(100L),eq(7L));
        expected.forEach((id,qty) -> verify(stock).decreaseOnHandOrFail(id,qty));
        if(change.equals("REPLACE") || change.equals("REMOVE")) verify(stock,never()).decreaseOnHandOrFail(eq(20L),any());
        if(change.equals("FREE_ONLY")){
            verify(stock,never()).decreaseOnHandOrFail(eq(10L),any());
            verifyNoInteractions(dep(SalePaymentRepository.class),dep(AccountsReceivableRepository.class),dep(SaleSessionAccumulatorRepository.class));
        }
        if(change.equals("REMOVE")) verify(sales,never()).setFiscalGiftReference(any(),any(),any());
        else {
            verify(sales).saveGiftContext(100L,request.getGiftContext());
            verify(sales).setFiscalGiftReference(eq(100L),eq(new BigDecimal("50")),eq(change.equals("TAX31")?"31":"21"));
        }
        assertThat(original.getGiftContext() == null ? null : original.getGiftContext().toJson()).isEqualTo(beforeContext);
        verify(dep(ProformaRepository.class)).markAsConverted(50L,100L,7L);
        verify(sales).updateSourceProformaId(100L,50L);
        verify(dep(DocumentSeriesRepository.class)).incrementNextNumber(1L);
    }

    @Test void keepsExistingInternalProductStockInTheFinalAggregate(){
        originalItems.add(ProformaItem.builder().productId(40L).quantity(new BigDecimal("4")).facturableSunat(false)
            .affectsStock(true).lineKind(LineKind.VENDIDO).build());
        request.setItems(List.of(paid(),gift(30L)));
        service.create(request,"seller");
        verify(reservations).prepareStockForSale(argThat(q -> q.size()==3 && q.get(40L).compareTo(new BigDecimal("4"))==0
            && !q.containsKey(20L)),eq(50L),isNull(),eq(100L),eq(7L));
        verify(stock).decreaseOnHandOrFail(40L,new BigDecimal("4"));
    }

    @ParameterizedTest @ValueSource(strings={"UNCONFIRMED","MISSING_CONTEXT","BAD_DISTRICT","REFERENCE","ONLY31","ZERO_NORMAL","CREDIT","ALREADY_CONVERTED"})
    void rejectsInvalidChangesBeforeDiscountingStockOrPaying(String problem){
        switch(problem){
            case "UNCONFIRMED" -> request.getGiftContext().setAmazonConfirmed(false);
            case "MISSING_CONTEXT" -> request.setGiftContext(null);
            case "BAD_DISTRICT" -> request.getGiftContext().setDeliveryUbigeo("999999");
            case "REFERENCE" -> request.getItems().get(1).setGiftReferenceUnitValue(null);
            case "ONLY31" -> { request.setTaxStatus(TaxStatus.GRAVADA); request.setGiftContext(context("31")); request.setItems(List.of(gift(20L))); }
            case "ZERO_NORMAL" -> request.getItems().getFirst().setUnitPriceOverride(BigDecimal.ZERO);
            case "CREDIT" -> request.setPaymentType(PaymentType.CREDITO);
            case "ALREADY_CONVERTED" -> original.setStatus(ProformaStatus.CONVERTIDA);
        }
        assertThatThrownBy(()->service.create(request,"seller")).isInstanceOf(InvalidSaleV2Exception.class);
        verify(stock,never()).decreaseOnHandOrFail(any(),any());
        verifyNoInteractions(dep(SalePaymentRepository.class));
        verify(dep(ProformaRepository.class),never()).markAsConverted(any(),any(),any());
        verify(dep(DocumentSeriesRepository.class),never()).incrementNextNumber(any());
    }

    @Test void modifiedOrderStillReplaysTheOriginalResultAfterAResponseIsLost(){
        var mapper = new ObjectMapper().findAndRegisterModules();
        var ledger = mock(SaleCreateIdempotencyRepository.class);
        var stored = new java.util.concurrent.atomic.AtomicReference<SaleCreateIdempotencyRepository.Entry>();
        when(ledger.acquire(eq(7L),any(),any())).thenAnswer(call -> {
            if(stored.get()==null) stored.set(new SaleCreateIdempotencyRepository.Entry(call.getArgument(2),null));
            return stored.get();
        });
        doAnswer(call -> { stored.set(new SaleCreateIdempotencyRepository.Entry(stored.get().requestHash(),call.getArgument(3)));return null; })
            .when(ledger).complete(eq(7L),any(),eq(100L),anyString());
        var idempotent = new CreateIdempotentSaleV2Service(service,dep(UserRepository.class),ledger,mapper);
        request.setIdempotencyKey(UUID.randomUUID().toString());
        request.setItems(List.of(paid(),gift(30L)));
        var first = idempotent.create(request,"seller");
        original.setStatus(ProformaStatus.CONVERTIDA);
        var replay = idempotent.create(request,"seller");
        assertThat(replay).usingRecursiveComparison().isEqualTo(first);
        verify(reservations,times(1)).prepareStockForSale(any(),eq(50L),any(),any(),any());
        verify(dep(ProformaRepository.class),times(1)).markAsConverted(50L,100L,7L);
        request.getItems().get(1).setQuantity(new BigDecimal("2"));
        assertThatThrownBy(()->idempotent.create(request,"seller")).isInstanceOf(SaleIdempotencyConflictException.class);
    }

    @Test void preservesLegacy31ButDoesNotAssignItToNewGiftsByOmission(){
        original.setGiftContext(null); request.setGiftContext(null);
        service.create(request,"seller");
        verify(sales).setFiscalGiftReference(100L,new BigDecimal("50"),"31");
        originalItems.remove(1);
        assertThatThrownBy(()->service.create(request,"seller")).isInstanceOf(InvalidSaleV2Exception.class)
            .hasMessageContaining("Completa el tratamiento");
    }

    @Test void aReservationConflictStopsConversionAndCanBeCorrected(){
        doThrow(new StockReservationException("Stock reservado por otra proforma")).when(reservations)
            .prepareStockForSale(any(),any(),any(),any(),any());
        assertThatThrownBy(()->service.create(request,"seller")).isInstanceOf(StockReservationException.class);
        verify(stock,never()).decreaseOnHandOrFail(any(),any());
        verifyNoInteractions(dep(SalePaymentRepository.class));
        verify(dep(ProformaRepository.class),never()).markAsConverted(any(),any(),any());
    }
}
