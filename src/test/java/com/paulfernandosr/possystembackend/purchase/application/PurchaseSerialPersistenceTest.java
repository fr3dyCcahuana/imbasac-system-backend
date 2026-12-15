package com.paulfernandosr.possystembackend.purchase.application;

import com.paulfernandosr.possystembackend.purchase.domain.*;
import com.paulfernandosr.possystembackend.purchase.domain.exception.PurchaseApiException;
import com.paulfernandosr.possystembackend.purchase.domain.model.ProductFlags;
import com.paulfernandosr.possystembackend.purchase.domain.port.output.*;
import com.paulfernandosr.possystembackend.stock.domain.port.input.StockService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PurchaseSerialPersistenceTest {
    final PurchaseRepository purchases=mock(PurchaseRepository.class);
    final ProductFlagsRepository flags=mock(ProductFlagsRepository.class);
    final ProductSerialUnitRepository serials=mock(ProductSerialUnitRepository.class);
    final StockService stock=mock(StockService.class);
    final PurchaseStockEntryService entry=new PurchaseStockEntryService(purchases,flags,serials,stock);
    final RegisterPurchaseWithStockService create=new RegisterPurchaseWithStockService(purchases,flags,serials,entry);
    Purchase persisted;
    final List<PurchaseSerialUnit> stored=new ArrayList<>();
    @BeforeEach void setup() {
        when(flags.findById(10L)).thenReturn(Optional.of(ProductFlags.builder().id(10L).manageBySerial(true).affectsStock(true).category("MOTOCICLETAS").build()));
        when(serials.findExistingIdentifiers(anySet(),anySet(),anySet())).thenReturn(List.of());
        when(purchases.create(any(),eq("operador"))).thenAnswer(call->{
            Purchase input=call.getArgument(0);input.setId(20L);input.getItems().getFirst().setId(30L);
            // The real purchase repository persists header/detail, never the serial list.
            persisted=Purchase.builder().id(20L).entryDate(input.getEntryDate()).status("REGISTRADA").stockEntryStatus("PENDING")
                .items(List.of(PurchaseItem.builder().id(30L).productId(10L).lineNumber(1).description("Moto de prueba").quantity(BigDecimal.valueOf(2)).unitCost(BigDecimal.TEN).build())).build();
            return input;
        });
        when(purchases.findByIdWithItems(20L)).thenAnswer(call->{ persisted.getItems().getFirst().setSerialUnits(new ArrayList<>(stored)); return Optional.of(persisted); });
        when(purchases.findByIdWithItemsForUpdate(20L)).thenAnswer(call->{ persisted.getItems().getFirst().setSerialUnits(new ArrayList<>(stored));return Optional.of(persisted); });
        doAnswer(call->{ for(PurchaseSerialUnit unit:call.<List<PurchaseSerialUnit>>getArgument(2)) {
            unit.setId((long)stored.size()+1);unit.setStatus("PENDIENTE_INGRESO");stored.add(unit);
        } return null; }).when(serials).insertPendingInboundSerialUnits(eq(30L),eq(10L),anyList());
        doAnswer(call->{ stored.forEach(unit->unit.setStatus("EN_ALMACEN")); return null; }).when(serials).markSerialUnitsByPurchaseItemAsInWarehouse(30L);
        doAnswer(call->{ persisted.setStockEntryStatus("LOADED"); return null; }).when(purchases).markStockEntryLoaded(20L,"operador");
    }
    static PurchaseSerialUnit unit(int number) {
        return PurchaseSerialUnit.builder().vin("TESTVIN"+number).chassisNumber("TESTCHASSIS"+number).engineNumber("TESTENGINE"+number)
            .color("AZUL").yearMake(Year.now().getValue()).duaNumber("TESTDUA").duaItem(number).build();
    }
    Purchase request(int days) {
        return Purchase.builder().entryDate(LocalDate.now(ZoneId.of("America/Lima")).plusDays(days)).items(List.of(PurchaseItem.builder().productId(10L)
            .quantity(BigDecimal.valueOf(2)).unitCost(BigDecimal.TEN).serialUnits(List.of(unit(1),unit(2))).build())).build();
    }
    @ParameterizedTest @ValueSource(ints={-1,0,1})
    void serialsSurviveRegistrationForPastTodayAndFutureEntryDates(int days) {
        Purchase result=create.createPurchase(request(days),"operador");
        assertThat(result.getItems().getFirst().getSerialUnits()).hasSize(2).allSatisfy(unit->assertThat(unit.getId()).isNotNull());
        if(days<=0) {
            assertThat(result.getStockEntryStatus()).isEqualTo("LOADED");
            var ordered=inOrder(serials,stock);
            ordered.verify(serials).insertPendingInboundSerialUnits(eq(30L),eq(10L),anyList());
            ordered.verify(stock).registerInbound(10L,BigDecimal.valueOf(2),BigDecimal.TEN,"IN_PURCHASE","purchase_item",30L);
            ordered.verify(serials).markSerialUnitsByPurchaseItemAsInWarehouse(30L);
            assertThat(result.getItems().getFirst().getSerialUnits()).allSatisfy(unit->assertThat(unit.getStatus()).isEqualTo("EN_ALMACEN"));
        } else {
            assertThat(result.getStockEntryStatus()).isEqualTo("PENDING");verifyNoInteractions(stock);
            assertThat(result.getItems().getFirst().getSerialUnits()).allSatisfy(unit->assertThat(unit.getStatus()).isEqualTo("PENDIENTE_INGRESO"));
        }
        verify(serials,never()).insertInboundSerialUnits(anyLong(),anyLong(),anyList());
    }
    @Test void anIncompleteReloadCannotPostStockOrMarkThePurchaseLoaded() {
        when(flags.findById(11L)).thenReturn(Optional.of(ProductFlags.builder().id(11L).manageBySerial(false).affectsStock(true).build()));
        persisted=Purchase.builder().id(20L).entryDate(LocalDate.now(ZoneId.of("America/Lima"))).stockEntryStatus("PENDING")
            .items(List.of(PurchaseItem.builder().id(31L).productId(11L).quantity(BigDecimal.ONE).unitCost(BigDecimal.TEN).lineNumber(1).build(),
                PurchaseItem.builder().id(30L).productId(10L).quantity(BigDecimal.valueOf(2)).lineNumber(2).build())).build();
        assertThatThrownBy(()->entry.loadStockIfPending(20L,"operador")).isInstanceOfSatisfying(PurchaseApiException.class,
            error->assertThat(error.getCode()).isEqualTo("PURCHASE_SERIALS_INCOMPLETE"));
        verifyNoInteractions(stock);verify(purchases,never()).markStockEntryLoaded(anyLong(),anyString());
    }
    @Test void aRepeatedStockLoadNeverPostsTheSameInboundTwice() {
        create.createPurchase(request(0),"operador");entry.loadStockIfPending(20L,"operador");
        verify(stock,times(1)).registerInbound(anyLong(),any(),any(),anyString(),anyString(),anyLong());
        assertThat(stored).hasSize(2);
    }
    @Test void serialStorageFailureNeverReachesTheStockLoader() {
        doThrow(new IllegalStateException("storage failure")).when(serials).insertPendingInboundSerialUnits(anyLong(),anyLong(),anyList());
        assertThatThrownBy(()->create.createPurchase(request(0),"operador")).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(stock);verify(purchases,never()).findByIdWithItemsForUpdate(anyLong());
    }
    @Test void incompleteInitialInputIsRejectedBeforeThePurchaseIsCreated() {
        Purchase input=request(0);input.getItems().getFirst().setSerialUnits(List.of(unit(1)));
        assertThatThrownBy(()->create.createPurchase(input,"operador")).isInstanceOf(PurchaseApiException.class);
        verify(purchases,never()).create(any(),anyString());verifyNoInteractions(stock);
    }

    @Test void duplicateIdentifiersAcrossTwoLinesPointToBothUnitsBeforeAnyWrite() {
        PurchaseItem first = PurchaseItem.builder().productId(10L).quantity(BigDecimal.ONE)
                .unitCost(BigDecimal.TEN).serialUnits(List.of(unit(1))).build();
        PurchaseItem second = PurchaseItem.builder().productId(10L).quantity(BigDecimal.ONE)
                .unitCost(BigDecimal.TEN).serialUnits(List.of(unit(1))).build();
        Purchase input = Purchase.builder().items(List.of(first, second)).build();

        assertThatThrownBy(() -> create.createPurchase(input, "operador"))
                .isInstanceOfSatisfying(PurchaseApiException.class, error -> {
                    assertThat(error.getCode()).isEqualTo("DUPLICATE_SERIAL_IDENTIFIERS");
                    assertThat(error.getErrors()).extracting(e -> e.getPath()).contains(
                            "items[0].serialUnits[0].vin", "items[1].serialUnits[0].vin");
                });
        verify(purchases, never()).create(any(), anyString());
        verifyNoInteractions(stock);
    }
}
