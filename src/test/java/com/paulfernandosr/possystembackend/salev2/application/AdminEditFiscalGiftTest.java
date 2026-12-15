package com.paulfernandosr.possystembackend.salev2.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paulfernandosr.possystembackend.salev2.domain.exception.InvalidSaleV2Exception;
import com.paulfernandosr.possystembackend.salev2.domain.model.*;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.*;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2AdminEditRequest;
import com.paulfernandosr.possystembackend.user.domain.User;
import com.paulfernandosr.possystembackend.user.domain.port.output.UserRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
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

class AdminEditFiscalGiftTest {
    private final Map<Class<?>, Object> dependencies = new HashMap<>();
    private AdminEditSaleV2BeforeSunatService service;
    private SaleV2Repository sales;
    private ProductStockRepository stocks;
    private SalePaymentRepository payments;
    private SaleSessionAccumulatorRepository cash;
    private SaleV2Repository.LockedEditableSale current;

    @BeforeEach void setup() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            "seller", null, List.of(new SimpleGrantedAuthority("MANAGE_SALES"))));
        var constructor = AdminEditSaleV2BeforeSunatService.class.getDeclaredConstructors()[0];
        Object[] args = Arrays.stream(constructor.getParameterTypes()).map(type -> dependencies.computeIfAbsent(type,
            t -> t == ObjectMapper.class ? new ObjectMapper().findAndRegisterModules()
                : t == FiscalGiftPolicy.class ? new FiscalGiftPolicy(true, true, code -> java.util.Set.of("170101", "250101", "210308").contains(code))
                : mock(t, call -> call.getMethod().getName().equals("insertSaleItem") ? 100L : Answers.RETURNS_DEFAULTS.answer(call))
        )).toArray();
        service = (AdminEditSaleV2BeforeSunatService) constructor.newInstance(args);
        sales = dep(SaleV2Repository.class);
        stocks = dep(ProductStockRepository.class);
        payments = dep(SalePaymentRepository.class);
        cash = dep(SaleSessionAccumulatorRepository.class);
        when(dep(UserRepository.class).findByUsername("seller")).thenReturn(Optional.of(User.builder().id(7L).username("seller").build()));
        current = SaleV2Repository.LockedEditableSale.builder()
            .id(61L).saleSessionId(12L).docType("BOLETA").series("B001").number(11L)
            .issueDate(LocalDate.of(2026,11,28)).priceList("A").currency("PEN")
            .customerDocType("DNI").customerDocNumber("12345678").customerName("Cliente")
            .taxStatus("NO_GRAVADA").taxReason("20").igvRate(new BigDecimal("18")).igvIncluded(false)
            .paymentType("CONTADO").status("EMITIDA").sunatStatus("NO_ENVIADO")
            .total(BigDecimal.ZERO).discountTotal(BigDecimal.ZERO).giftContext(context(TaxStatus.NO_GRAVADA)).build();
        when(sales.lockEditableById(61L)).thenReturn(current);
        when(sales.findItemsBySaleId(61L)).thenReturn(List.of(oldGift()));
        for (long id : List.of(10L, 20L)) {
            when(dep(ProductSnapshotRepository.class).findSnapshotById(id)).thenReturn(ProductSnapshot.builder()
                .id(id).sku("P"+id).name("Producto "+id).priceA(new BigDecimal("100"))
                .giftAllowed(true).facturableSunat(true).affectsStock(true).manageBySerial(false).build());
        }
        var balance = StockMovementBalance.builder().quantityOnHand(BigDecimal.TEN).averageCost(BigDecimal.ONE).build();
        when(stocks.increaseOnHand(anyLong(), any())).thenReturn(balance);
        when(stocks.decreaseOnHandOrFail(anyLong(), any())).thenReturn(balance);
    }
    @AfterEach void cleanup() { SecurityContextHolder.clearContext(); }
    @Test void convertedSaleCanSwitchToGenericCustomerWithoutRetainingPreviousIdentityOrChangingReceipt() {
        when(dep(CounterSaleConversionSupport.class).isConverted(61L)).thenReturn(true);
        current.setCustomerId(99L);
        current.setCustomerDocType("RUC");
        var body = SaleV2AdminEditRequest.builder().customerDocType("GEN").customerDocNumber("0").customerName("VENTA DIARIA")
                .customerAddress("-").editReason("Corregir cliente de venta convertida")
                .items(List.of(SaleV2AdminEditRequest.Item.builder().productId(20L).quantity(BigDecimal.ONE)
                        .lineKind(LineKind.VENDIDO).unitPriceOverride(new BigDecimal("100")).build()))
                .payment(SaleV2AdminEditRequest.Payment.builder().method(PaymentMethod.EFECTIVO).build()).build();
        service.edit(61L, body, "seller");
        var header = mockingDetails(sales).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("updateHeaderForAdminEdit")).findFirst().orElseThrow();
        assertThat(header.getArguments()[3]).isNull();
        assertThat(header.getArguments()[4]).isEqualTo("GEN");
        verifyNoInteractions(payments, cash);
    }
    @SuppressWarnings("unchecked") private <T> T dep(Class<T> type) { return (T) dependencies.get(type); }
    private FiscalGiftContext context(TaxStatus tax) {
        return FiscalGiftContext.builder().affectationCode(tax == TaxStatus.NO_GRAVADA ? "21" : "31")
            .amazonConfirmed(true).deliveryUbigeo("170101").deliveryAddress("Av. Tambopata 854").build();
    }
    private SaleV2Repository.SaleItemForVoid oldGift() {
        return SaleV2Repository.SaleItemForVoid.builder().id(200L).productId(10L).quantity(new BigDecimal("2"))
            .lineKind("OBSEQUIO").affectsStock(true).giftReferenceUnitValue(new BigDecimal("50"))
            .giftAffectationCode("21").giftReason("Entrega gratuita").build();
    }
    private SaleV2AdminEditRequest request(boolean mixed, TaxStatus tax) {
        var items = new ArrayList<SaleV2AdminEditRequest.Item>();
        items.add(SaleV2AdminEditRequest.Item.builder().productId(10L).quantity(new BigDecimal("2"))
            .unitPriceOverride(BigDecimal.ZERO).lineKind(LineKind.OBSEQUIO).giftReason("Entrega gratuita")
            .giftReferenceUnitValue(new BigDecimal("50")).build());
        if (mixed) items.add(SaleV2AdminEditRequest.Item.builder().productId(20L).quantity(BigDecimal.ONE)
            .lineKind(LineKind.VENDIDO).unitPriceOverride(new BigDecimal("100")).build());
        return SaleV2AdminEditRequest.builder().issueDate(current.getIssueDate()).priceList(PriceList.A)
            .taxStatus(tax).taxReason(tax == TaxStatus.NO_GRAVADA ? "20" : null)
            .igvRate(new BigDecimal("18")).igvIncluded(false).editReason("Corrección de productos")
            .giftContext(context(tax)).items(items)
            .payment(mixed ? SaleV2AdminEditRequest.Payment.builder().method(PaymentMethod.EFECTIVO).build() : null).build();
    }

    @ParameterizedTest
    @CsvSource({"BOLETA,false,NO_GRAVADA,0", "FACTURA,false,NO_GRAVADA,0",
        "BOLETA,true,NO_GRAVADA,100", "FACTURA,true,NO_GRAVADA,100",
        "BOLETA,true,GRAVADA,118", "FACTURA,true,GRAVADA,118"})
    void editsBothDocumentTypesAndReconcilesPaymentsStockAndFiscalMetadata(
            String doc, boolean mixed, TaxStatus tax, String total) {
        current.setDocType(doc);
        if (doc.equals("FACTURA")) { current.setCustomerDocType("RUC"); current.setCustomerDocNumber("20123456789"); }
        var body = request(mixed, tax);
        var result = service.edit(61L, body, "seller");
        assertThat(result.getTotal()).isEqualByComparingTo(total);
        assertThat(result.getAccountsReceivableId()).isNull();
        verify(stocks).increaseOnHand(10L, new BigDecimal("2"));
        verify(stocks).decreaseOnHandOrFail(10L, new BigDecimal("2"));
        verify(sales).setFiscalGiftReference(100L, new BigDecimal("50"), tax == TaxStatus.NO_GRAVADA ? "21" : "31");
        verify(sales).saveGiftContext(61L, body.getGiftContext());
        verify(payments).deleteBySaleId(61L);
        if (mixed) {
            verify(stocks).decreaseOnHandOrFail(20L, BigDecimal.ONE);
            verify(payments).insert(eq(61L), eq("EFECTIVO"), argThat(v -> v.compareTo(new BigDecimal(total)) == 0));
            verify(cash).addSaleIncomeAndDiscount(eq(12L), argThat(v -> v.compareTo(new BigDecimal(total)) == 0), any());
        } else {
            verify(payments, never()).insert(any(), any(), any());
            verifyNoInteractions(cash);
        }
        verifyNoInteractions(dep(AccountsReceivableRepository.class));
        verify(sales).insertEditHistory(eq(61L), anyString(), eq(7L), eq("seller"),
            contains("\"giftAffectationCode\":\"21\""), contains("\"affectationCode\":\""+body.getGiftContext().getAffectationCode()+"\""));
    }

    @Test void removingTheLastPaidProductLeavesNoPaymentOrReceivable() {
        current.setTotal(new BigDecimal("100"));
        var result = service.edit(61L, request(false, TaxStatus.NO_GRAVADA), "seller");
        assertThat(result.getTotal()).isZero();
        verify(payments).deleteBySaleId(61L);
        verify(payments, never()).insert(any(), any(), any());
        verify(cash).subtractSaleIncomeAndDiscount(eq(12L), eq(new BigDecimal("100")), any());
        verify(cash, never()).addSaleIncomeAndDiscount(any(), any(), any());
        verifyNoInteractions(dep(AccountsReceivableRepository.class));
    }

    @Test void removingAllGiftsClearsDeliveryDeclarationAndCreatesOnlyThePaidLine() {
        var body = request(true, TaxStatus.NO_GRAVADA);
        body.setItems(List.of(body.getItems().get(1)));
        body.setGiftContext(null);
        var result = service.edit(61L, body, "seller");
        assertThat(result.getTotal()).isEqualByComparingTo("100");
        verify(sales).saveGiftContext(61L, null);
        verify(sales, never()).setFiscalGiftReference(any(), any(), any());
        verify(stocks).increaseOnHand(10L, new BigDecimal("2"));
        verify(stocks, never()).decreaseOnHandOrFail(eq(10L), any());
    }

    @Test void legacyMixedBonificationIsKeptAs31UntilTheOperatorChangesTaxTreatment() {
        current.setGiftContext(null);
        var body = request(true, TaxStatus.NO_GRAVADA);
        body.setGiftContext(null);
        service.edit(61L, body, "seller");
        verify(sales).setFiscalGiftReference(100L, new BigDecimal("50"), "31");
    }

    @ParameterizedTest @ValueSource(strings={"ACEPTADO","ENVIADO","PENDIENTE","ERROR_COMUNICACION","DESCONOCIDO"})
    void sentOrUncertainDocumentsCannotBeEdited(String status) {
        current.setSunatStatus(status);
        assertThatThrownBy(() -> service.edit(61L, request(true, TaxStatus.NO_GRAVADA), "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("SUNAT");
        verifyNoInteractions(stocks, payments, cash);
        verify(sales, never()).deleteItemsBySaleId(any());
    }

    @Test void a31GiftStillNeedsAPaidProduct() {
        assertThatThrownBy(() -> service.edit(61L, request(false, TaxStatus.GRAVADA), "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class);
        verify(stocks, never()).increaseOnHand(any(), any());
        verify(sales, never()).deleteItemsBySaleId(any());
    }

    @Test void a21DeliveryNeedsAConfirmedEligibleDestination() {
        var body = request(false, TaxStatus.NO_GRAVADA);
        body.getGiftContext().setAmazonConfirmed(false);
        assertThatThrownBy(() -> service.edit(61L, body, "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("Confirma");
        body.getGiftContext().setAmazonConfirmed(true);
        body.getGiftContext().setDeliveryUbigeo("150101");
        assertThatThrownBy(() -> service.edit(61L, body, "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("ubigeo");
        verify(stocks, never()).increaseOnHand(any(), any());
        verify(sales, never()).deleteItemsBySaleId(any());
    }

    @Test void aZeroPriceNormalLineCannotBeUsedInAFreeTransfer() {
        var body = request(true, TaxStatus.NO_GRAVADA);
        body.getItems().get(1).setUnitPriceOverride(BigDecimal.ZERO);
        assertThatThrownBy(() -> service.edit(61L, body, "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("únicamente líneas de obsequio");
        verify(stocks, never()).increaseOnHand(any(), any());
    }

    @Test void giftReferenceAndProductFlagsAreRevalidatedBeforeStockChanges() {
        var body = request(false, TaxStatus.NO_GRAVADA);
        body.getItems().getFirst().setGiftReferenceUnitValue(null);
        assertThatThrownBy(() -> service.edit(61L, body, "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("referencial");
        body.getItems().getFirst().setGiftReferenceUnitValue(new BigDecimal("50"));
        dep(ProductSnapshotRepository.class).findSnapshotById(10L).setGiftAllowed(false);
        assertThatThrownBy(() -> service.edit(61L, body, "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("Permite obsequio");
        verify(stocks, never()).increaseOnHand(any(), any());
    }

    @Test void aGiftCannotHaveAPriceToChargeOrAnOmittedDeclaration() {
        var body = request(false, TaxStatus.NO_GRAVADA);
        body.getItems().getFirst().setUnitPriceOverride(BigDecimal.ONE);
        assertThatThrownBy(() -> service.edit(61L, body, "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("cobro cero");
        body.getItems().getFirst().setUnitPriceOverride(BigDecimal.ZERO);
        body.setGiftContext(null);
        assertThatThrownBy(() -> service.edit(61L, body, "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("Recarga");
        verify(sales, never()).deleteItemsBySaleId(any());
    }

    @Test void keepsTheOperatorConfirmedOllacheaDestinationWhenEditingGifts() {
        var body = request(false, TaxStatus.NO_GRAVADA);
        body.getGiftContext().setDeliveryUbigeo("210308");
        assertThat(service.edit(61L, body, "seller").getTotal()).isEqualByComparingTo("0");
        verify(sales).saveGiftContext(eq(61L), eq(body.getGiftContext()));
        verify(payments, never()).insert(any(), any(), any());
    }

    @Test void normalEditingKeepsItsExistingPaymentPath() {
        when(sales.findItemsBySaleId(61L)).thenReturn(List.of());
        current.setGiftContext(null);
        var body = request(true, TaxStatus.GRAVADA);
        body.setItems(List.of(body.getItems().get(1)));
        body.setGiftContext(null);
        assertThat(service.edit(61L, body, "seller").getTotal()).isEqualByComparingTo("118");
        verify(payments).insert(eq(61L), eq("EFECTIVO"), argThat(v -> v.compareTo(new BigDecimal("118")) == 0));
        verify(sales, never()).saveGiftContext(any(), any());
        verifyNoInteractions(cash);
    }

    @Test void stockFailureDoesNotWriteAPaymentOrHistory() {
        doThrow(new InvalidSaleV2Exception("Stock insuficiente para P10")).when(stocks).decreaseOnHandOrFail(eq(10L), any());
        assertThatThrownBy(() -> service.edit(61L, request(true, TaxStatus.NO_GRAVADA), "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("Stock insuficiente");
        verifyNoInteractions(payments, cash);
        verify(sales, never()).insertEditHistory(any(), any(), any(), any(), any(), any());
    }

    @Test void aClosedCashSessionGivesAnActionableErrorAndStopsTheTransaction() {
        doThrow(new InvalidSaleV2Exception("Sesión no abierta")).when(cash).subtractSaleIncomeAndDiscount(any(), any(), any());
        assertThatThrownBy(() -> service.edit(61L, request(true, TaxStatus.NO_GRAVADA), "seller"))
            .isInstanceOf(InvalidSaleV2Exception.class).hasMessageContaining("caja original").hasMessageContaining("No se guardaron");
        verify(cash, never()).addSaleIncomeAndDiscount(any(), any(), any());
    }

    @Test void aRepeatedIdenticalEditReversesAndReappliesTheStockWithoutCreatingAnotherSale() {
        var body = request(false, TaxStatus.NO_GRAVADA);
        var quantity = new java.util.concurrent.atomic.AtomicReference<>(new BigDecimal("8"));
        when(stocks.increaseOnHand(eq(10L), any())).thenAnswer(call -> {
            quantity.updateAndGet(v -> v.add(call.getArgument(1)));
            return StockMovementBalance.builder().quantityOnHand(quantity.get()).averageCost(BigDecimal.ONE).build();
        });
        when(stocks.decreaseOnHandOrFail(eq(10L), any())).thenAnswer(call -> {
            quantity.updateAndGet(v -> v.subtract(call.getArgument(1)));
            return StockMovementBalance.builder().quantityOnHand(quantity.get()).averageCost(BigDecimal.ONE).build();
        });
        assertThat(service.edit(61L, body, "seller").getSaleId()).isEqualTo(61L);
        assertThat(service.edit(61L, body, "seller").getSaleId()).isEqualTo(61L);
        assertThat(quantity.get()).isEqualByComparingTo("8");
        verify(stocks,times(2)).increaseOnHand(10L, new BigDecimal("2"));
        verify(stocks,times(2)).decreaseOnHandOrFail(10L, new BigDecimal("2"));
        verifyNoInteractions(cash);

    }
    @ParameterizedTest @ValueSource(strings={"NO_GRAVADA", "GRAVADA"})
    void convertsCashToCreditWithGiftsAndOnlyFinancesThePayableGoods(String tax) {
        current.setCustomerId(80L); current.setTotal(new BigDecimal("100"));
        var body = request(true, TaxStatus.valueOf(tax));
        body.setPaymentType(PaymentType.CREDITO); body.setPayment(null);
        body.setCreditDays(15); body.setDueDate(current.getIssueDate().plusDays(15));
        when(dep(AccountsReceivableRepository.class).insert(any(),any(),any(),any(),any(),any(),any(),any())).thenReturn(300L);
        var response = service.edit(61L, body, "seller");
        BigDecimal expected = new BigDecimal(tax.equals("GRAVADA") ? "118" : "100");
        assertThat(response.getPaymentType()).isEqualTo(PaymentType.CREDITO);
        assertThat(response.getAccountsReceivableId()).isEqualTo(300L);
        verify(sales).updatePaymentTypeForAdminEdit(61L, "CREDITO");
        verify(cash).subtractSaleIncomeAndDiscount(12L, new BigDecimal("100"), BigDecimal.ZERO);
        verify(cash, never()).addSaleIncomeAndDiscount(any(),any(),any());
        verify(payments).deleteBySaleId(61L); verify(payments,never()).insert(any(),any(),any());
        verify(dep(AccountsReceivableRepository.class)).insert(eq(61L),eq(80L),any(),eq(body.getDueDate()),argThat(v -> v.compareTo(expected)==0),eq(BigDecimal.ZERO),argThat(v -> v.compareTo(expected)==0),anyString());
    }
    @Test void convertsUnpaidCreditToCashWithoutSubtractingCashThatWasNeverCollected() {
        current.setPaymentType("CREDITO"); current.setCustomerId(80L); current.setTotal(new BigDecimal("100"));
        when(dep(AccountsReceivableRepository.class).lockBySaleId(61L)).thenReturn(AccountsReceivableRepository.LockedAr.builder().id(300L).paidAmount(BigDecimal.ZERO).build());
        var body=request(true, TaxStatus.NO_GRAVADA); body.setPaymentType(PaymentType.CONTADO);
        var response=service.edit(61L,body,"seller");
        assertThat(response.getAccountsReceivableId()).isNull();
        verify(dep(AccountsReceivableRepository.class)).deleteBySaleId(61L);
        verify(sales).updatePaymentTypeForAdminEdit(61L,"CONTADO");
        verify(cash).addSaleIncomeAndDiscount(eq(12L),argThat(v -> v.compareTo(new BigDecimal("100"))==0),any());
        verify(cash,never()).subtractSaleIncomeAndDiscount(any(),any(),any());
        verify(payments).insert(eq(61L),eq("EFECTIVO"),argThat(v -> v.compareTo(new BigDecimal("100"))==0));
    }
    @Test void repeatedCashToCreditEditDoesNotCreateTwoDebtsOrReverseTheCashTwice() {
        current.setCustomerId(80L); current.setTotal(new BigDecimal("100"));
        var body=request(true,TaxStatus.NO_GRAVADA);body.setPaymentType(PaymentType.CREDITO);body.setPayment(null);body.setCreditDays(15);
        var ar=new java.util.concurrent.atomic.AtomicReference<AccountsReceivableRepository.LockedAr>();
        when(dep(AccountsReceivableRepository.class).lockBySaleId(61L)).thenAnswer(call -> ar.get());
        when(dep(AccountsReceivableRepository.class).insert(any(),any(),any(),any(),any(),any(),any(),any())).thenAnswer(call -> { ar.set(AccountsReceivableRepository.LockedAr.builder().id(300L).paidAmount(BigDecimal.ZERO).build()); return 300L; });
        doAnswer(call -> { current.setPaymentType(call.getArgument(1)); return null; }).when(sales).updatePaymentTypeForAdminEdit(any(),any());
        service.edit(61L,body,"seller");service.edit(61L,body,"seller");
        verify(dep(AccountsReceivableRepository.class),times(1)).insert(any(),any(),any(),any(),any(),any(),any(),any());
        verify(cash,times(1)).subtractSaleIncomeAndDiscount(any(),any(),any());
        verify(dep(AccountsReceivableRepository.class),times(1)).updateBySaleId(any(),any(),any(),any(),any(),any(),any(),any());
    }
    @Test void creditWithPaymentsCannotBeConvertedOrEdited() {
        current.setPaymentType("CREDITO");current.setCustomerId(80L);
        when(dep(AccountsReceivableRepository.class).lockBySaleId(61L)).thenReturn(AccountsReceivableRepository.LockedAr.builder().id(300L).paidAmount(BigDecimal.ONE).build());
        var body=request(true,TaxStatus.NO_GRAVADA);body.setPaymentType(PaymentType.CONTADO);
        assertThatThrownBy(() -> service.edit(61L,body,"seller")).hasMessageContaining("abonos");
        verifyNoInteractions(stocks,payments,cash);verify(sales,never()).updatePaymentTypeForAdminEdit(any(),any());
    }
    @Test void closedOriginalCashSessionPreventsPaymentTypeConversion() {
        current.setCustomerId(80L);current.setTotal(new BigDecimal("100"));
        var body=request(true,TaxStatus.NO_GRAVADA);body.setPaymentType(PaymentType.CREDITO);body.setCreditDays(15);body.setPayment(null);
        doThrow(new InvalidSaleV2Exception("Caja cerrada")).when(cash).subtractSaleIncomeAndDiscount(any(),any(),any());
        assertThatThrownBy(() -> service.edit(61L,body,"seller")).hasMessageContaining("caja original").hasMessageContaining("No se guardaron");
        verify(dep(AccountsReceivableRepository.class),never()).insert(any(),any(),any(),any(),any(),any(),any(),any());
    }
    @Test void creditWithoutPositiveDueDateOrRegisteredCustomerStopsBeforeStock() {
        var body=request(true,TaxStatus.NO_GRAVADA);body.setPaymentType(PaymentType.CREDITO);body.setCreditDays(15);
        assertThatThrownBy(() -> service.edit(61L,body,"seller")).hasMessageContaining("cliente registrado");
        current.setCustomerId(80L);body.setDueDate(current.getIssueDate());body.setCreditDays(0);
        assertThatThrownBy(() -> service.edit(61L,body,"seller")).hasMessageContaining("crédito");
        verify(stocks,never()).decreaseOnHandOrFail(any(),any()); verify(stocks,never()).increaseOnHand(any(),any()); verifyNoInteractions(payments,cash);
    }

}
