package com.paulfernandosr.possystembackend.purchase.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paulfernandosr.possystembackend.purchase.domain.*;
import com.paulfernandosr.possystembackend.purchase.domain.exception.PurchaseApiException;
import com.paulfernandosr.possystembackend.purchase.domain.model.*;
import com.paulfernandosr.possystembackend.purchase.domain.port.output.*;
import com.paulfernandosr.possystembackend.stock.domain.port.input.StockService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PurchaseSerialRecoveryTest {
    final PurchaseRepository purchases=mock(PurchaseRepository.class);
    final ProductFlagsRepository flags=mock(ProductFlagsRepository.class);
    final ProductSerialUnitRepository serials=mock(ProductSerialUnitRepository.class);
    final StockService stock=mock(StockService.class);
    final PurchaseStockEntryService entry=mock(PurchaseStockEntryService.class);
    final UpdatePurchaseService service=new UpdatePurchaseService(purchases,flags,serials,stock,entry,new ObjectMapper().findAndRegisterModules());
    Purchase persisted;
    @BeforeEach void setup() {
        var first=PurchaseItem.builder().id(30L).lineNumber(1).productId(10L).description("Moto de prueba").quantity(BigDecimal.valueOf(2)).unitCost(BigDecimal.TEN).build();
        var second=PurchaseItem.builder().id(31L).lineNumber(2).productId(11L).description("Otra línea todavía sin series").quantity(BigDecimal.valueOf(3)).unitCost(BigDecimal.TEN).build();
        persisted=Purchase.builder().id(20L).status("REGISTRADA").stockEntryStatus("LOADED").total(BigDecimal.valueOf(50)).items(List.of(first,second)).build();
        when(purchases.findByIdWithItemsForUpdate(20L)).thenAnswer(c->Optional.of(persisted));when(purchases.findByIdWithItems(20L)).thenAnswer(c->Optional.of(persisted));
        when(purchases.lockSerialRecoveryState(30L,10L)).thenReturn(new SerialRecoveryState(BigDecimal.valueOf(2),0,1,BigDecimal.valueOf(2),0,0));
        when(flags.findById(10L)).thenReturn(Optional.of(ProductFlags.builder().id(10L).manageBySerial(true).affectsStock(true).category("MOTOCICLETAS").build()));
        when(serials.findExistingIdentifiersExcluding(anySet(),anySet(),anySet(),anySet())).thenReturn(List.of());
        when(purchases.getNextEditNumber(20L)).thenReturn(1);
        doAnswer(c->{ persisted.getItems().getFirst().setSerialUnits(c.getArgument(2)); return null; }).when(serials).insertInboundSerialUnits(eq(30L),eq(10L),anyList());
    }
    RecoverPurchaseSerialsRequest request() { return new RecoverPurchaseSerialsRequest("Recuperar identidades de la compra",BigDecimal.valueOf(2),List.of(PurchaseSerialPersistenceTest.unit(1),PurchaseSerialPersistenceTest.unit(2))); }
    void recover() { service.recoverSerials(20L,30L,request(),"operador"); }
    @Test void recoversOneMissingLineWithoutTouchingFinancialValuesStockOrTheOtherMissingLine() {
        Purchase result=service.recoverSerials(20L,30L,request(),"operador");
        assertThat(result.getItems().getFirst().getSerialUnits()).hasSize(2);
        assertThat(result.getItems().get(1).getSerialUnits()).isNull();assertThat(result.getTotal()).isEqualByComparingTo("50");
        verifyNoInteractions(stock,entry);verify(purchases,never()).updateHeaderForEdit(any(),anyString(),anyString());
        verify(purchases,never()).updateItemForEdit(anyLong(),any());verify(purchases,never()).refreshProductCostReferencesByPurchase(anyLong());
        verify(purchases).insertEditHistory(eq(20L),eq(1),anyString(),eq("operador"),anyString(),anyString());
    }
    @Test void aLostResponseCanBeRetriedWithoutAnotherInsertionOrAuditEdit() {
        recover();recover();verify(serials,times(1)).insertInboundSerialUnits(anyLong(),anyLong(),anyList());
        verify(purchases,times(1)).recordSerialRecoveryEdit(anyLong(),anyString(),anyString());
        verifyNoInteractions(stock,entry);
    }
    @Test void mismatchingExistingIdentitiesAreNeverReplaced() {
        persisted.getItems().getFirst().setSerialUnits(List.of(PurchaseSerialPersistenceTest.unit(99)));
        assertThatThrownBy(this::recover).isInstanceOfSatisfying(PurchaseApiException.class,e->assertThat(e.getCode()).isEqualTo("SERIAL_RECOVERY_ALREADY_PRESENT"));
        verify(serials,never()).insertInboundSerialUnits(anyLong(),anyLong(),anyList());
    }
    @ParameterizedTest @ValueSource(strings={"outbound","lineEdit","insufficient","untraceable","alreadyIdentified"})
    void ambiguousOrConsumedStockRequiresReconciliation(String condition) {
        var state=switch(condition) {
            case "outbound"->new SerialRecoveryState(BigDecimal.TEN,0,1,BigDecimal.valueOf(2),1,0);
            case "lineEdit"->new SerialRecoveryState(BigDecimal.TEN,0,1,BigDecimal.valueOf(2),0,1);
            case "insufficient"->new SerialRecoveryState(BigDecimal.ONE,0,1,BigDecimal.valueOf(2),0,0);
            case "alreadyIdentified"->new SerialRecoveryState(BigDecimal.valueOf(2),1,1,BigDecimal.valueOf(2),0,0);
            default->new SerialRecoveryState(BigDecimal.TEN,0,0,BigDecimal.ZERO,0,0);
        };
        when(purchases.lockSerialRecoveryState(30L,10L)).thenReturn(state);
        assertThatThrownBy(this::recover).isInstanceOfSatisfying(PurchaseApiException.class,e->assertThat(e.getCode()).isEqualTo("SERIAL_RECOVERY_RECONCILIATION_REQUIRED"));
        verify(serials,never()).insertInboundSerialUnits(anyLong(),anyLong(),anyList());verifyNoInteractions(stock,entry);
    }
    @Test void staleQuantityAndAnItemFromAnotherPurchaseAreRejected() {
        assertThatThrownBy(()->service.recoverSerials(20L,30L,new RecoverPurchaseSerialsRequest("Recuperar series",BigDecimal.valueOf(3),request().serialUnits()),"operador"))
            .isInstanceOfSatisfying(PurchaseApiException.class,e->assertThat(e.getCode()).isEqualTo("SERIAL_RECOVERY_STALE"));
        assertThatThrownBy(()->service.recoverSerials(20L,99L,request(),"operador")).isInstanceOf(PurchaseApiException.class);
        verify(serials,never()).insertInboundSerialUnits(anyLong(),anyLong(),anyList());
    }
    @Test void duplicateIdentifiersAndPartialListsAreRejectedBeforeAnyStockCheckOrWrite() {
        for(var units:List.of(List.of(PurchaseSerialPersistenceTest.unit(1)),List.of(PurchaseSerialPersistenceTest.unit(1),PurchaseSerialPersistenceTest.unit(1)))) {
            assertThatThrownBy(()->service.recoverSerials(20L,30L,new RecoverPurchaseSerialsRequest("Recuperar series",BigDecimal.valueOf(2),units),"operador")).isInstanceOf(PurchaseApiException.class);
        }
        verify(purchases,never()).lockSerialRecoveryState(anyLong(),anyLong());verify(serials,never()).insertInboundSerialUnits(anyLong(),anyLong(),anyList());
    }
    @Test void identifiersAlreadyInTheDatabaseAreNotAttachedAgain() {
        when(serials.findExistingIdentifiersExcluding(anySet(),anySet(),anySet(),anySet())).thenReturn(List.of(SerialIdentifierConflict.builder().id(999L).build()));
        assertThatThrownBy(this::recover).isInstanceOfSatisfying(PurchaseApiException.class,e->assertThat(e.getCode()).isEqualTo("DUPLICATE_SERIAL_IDENTIFIERS"));
        verify(serials,never()).insertInboundSerialUnits(anyLong(),anyLong(),anyList());
    }
    @Test void cancelledOrNotYetLoadedPurchasesCannotBeRecoveredAsWarehouseStock() {
        persisted.setStatus("ANULADA");assertThatThrownBy(this::recover).isInstanceOf(PurchaseApiException.class);
        persisted.setStatus("REGISTRADA");persisted.setStockEntryStatus("PENDING");assertThatThrownBy(this::recover).isInstanceOf(PurchaseApiException.class);
        verify(serials,never()).insertInboundSerialUnits(anyLong(),anyLong(),anyList());
    }
    @Test void aConcurrentIdentifierConflictHasAClearBusinessErrorAndCannotWriteAnAuditOfSuccess() {
        doThrow(new org.springframework.dao.DuplicateKeyException("private database detail")).when(serials).insertInboundSerialUnits(anyLong(),anyLong(),anyList());
        assertThatThrownBy(this::recover).isInstanceOfSatisfying(PurchaseApiException.class,error->{
            assertThat(error.getStatus()).isEqualTo(409);assertThat(error.getMessage()).doesNotContain("private database detail");
        });
        verify(purchases,never()).recordSerialRecoveryEdit(anyLong(),anyString(),anyString());verifyNoInteractions(stock,entry);
    }
}
