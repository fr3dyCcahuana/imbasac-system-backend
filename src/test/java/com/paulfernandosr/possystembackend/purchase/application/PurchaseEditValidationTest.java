package com.paulfernandosr.possystembackend.purchase.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paulfernandosr.possystembackend.purchase.domain.Purchase;
import com.paulfernandosr.possystembackend.purchase.domain.PurchaseItem;
import com.paulfernandosr.possystembackend.purchase.domain.PurchaseProduct;
import com.paulfernandosr.possystembackend.purchase.domain.PurchaseSerialUnit;
import com.paulfernandosr.possystembackend.purchase.domain.exception.PurchaseApiException;
import com.paulfernandosr.possystembackend.purchase.domain.model.ProductFlags;
import com.paulfernandosr.possystembackend.purchase.domain.port.output.ProductFlagsRepository;
import com.paulfernandosr.possystembackend.purchase.domain.port.output.ProductSerialUnitRepository;
import com.paulfernandosr.possystembackend.purchase.domain.port.output.PurchaseRepository;
import com.paulfernandosr.possystembackend.purchase.domain.port.output.PurchaseRepository.PurchaseEditStock;
import com.paulfernandosr.possystembackend.stock.domain.port.input.StockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PurchaseEditValidationTest {
    private static final long PURCHASE_ID = 10L;
    private static final long ITEM_ID = 40L;
    private static final long PRODUCT_ID = 20L;
    private static final String ACTOR = "operador";
    private static final String REASON = "Corregir el detalle de los repuestos";
    private static final BigDecimal ORIGINAL_QUANTITY = BigDecimal.valueOf(12);
    private static final BigDecimal ORIGINAL_COST = new BigDecimal("13.990000");
    private static final BigDecimal NEW_COST = new BigDecimal("27.98");

    private final PurchaseRepository purchases = mock(PurchaseRepository.class);
    private final ProductFlagsRepository flags = mock(ProductFlagsRepository.class);
    private final ProductSerialUnitRepository serials = mock(ProductSerialUnitRepository.class);
    private final StockService stock = mock(StockService.class);
    private final UpdatePurchaseService service = new UpdatePurchaseService(purchases, flags, serials,
            stock, mock(PurchaseStockEntryService.class), new ObjectMapper());
    private Purchase saved;

    @BeforeEach
    void loadPurchaseWithStock() {
        PurchaseItem original = PurchaseItem.builder().id(ITEM_ID).lineNumber(7).productId(PRODUCT_ID)
                .product(PurchaseProduct.builder().sku("REP-A").build())
                .quantity(ORIGINAL_QUANTITY).unitCost(ORIGINAL_COST).build();
        saved = Purchase.builder().id(PURCHASE_ID).status("REGISTRADA").stockEntryStatus("LOADED").editCount(2)
                .items(List.of(original)).build();
        when(purchases.findByIdWithItemsForUpdate(PURCHASE_ID)).thenReturn(Optional.of(saved));
        when(purchases.findByIdWithItems(PURCHASE_ID)).thenReturn(Optional.of(saved));
        when(flags.findById(PRODUCT_ID)).thenReturn(Optional.of(ProductFlags.builder().affectsStock(true).build()));
    }

    @Test
    void aCostChangeOnTheSameLineIdentifiesBothAmountsAndTheOriginalLine() {
        PurchaseItem edited = newLine();
        edited.setId(ITEM_ID);
        assertThatThrownBy(() -> save(edited)).isInstanceOfSatisfying(PurchaseApiException.class, error -> {
            assertThat(error.getCode()).isEqualTo("PURCHASE_ITEM_COST_CHANGE_NOT_ALLOWED");
            assertThat(error.getMessage()).contains("Línea 7 · REP-A", "13.99", "27.98", "agregar el mismo código");
        });
        verifyNoInteractions(stock);
    }

    @Test
    void aRejectedRemovalIdentifiesTheOmittedLineAndItsStockShortfall() {
        when(purchases.findStockForEdit(PRODUCT_ID))
                .thenReturn(new PurchaseEditStock(BigDecimal.valueOf(8), BigDecimal.ZERO));

        assertThatThrownBy(() -> save(newLine())).isInstanceOfSatisfying(PurchaseApiException.class, error -> {
            assertThat(error.getCode()).isEqualTo("INSUFFICIENT_STOCK_FOR_PURCHASE_EDIT");
            assertThat(error.getMessage()).contains("Línea 7 · REP-A", "retirar 12 unidades", "stock físico actual es 8");
            assertThat(error.getErrors()).singleElement().satisfies(field -> {
                assertThat(field.getPath()).isEqualTo("removedItems[40].quantity");
                assertThat(field.getExpected()).isEqualTo(BigDecimal.valueOf(8));
            });
        });
        verifyNoInteractions(stock);
    }

    @Test
    void theSameSkuWithANewCostCanReplaceAnExistingLineThroughOneEdit() {
        when(purchases.findStockForEdit(PRODUCT_ID)).thenReturn(new PurchaseEditStock(ORIGINAL_QUANTITY, BigDecimal.ZERO));
        when(purchases.getNextItemLineNumber(PURCHASE_ID)).thenReturn(12);
        PurchaseItem replacement = newLine();
        when(purchases.insertItem(PURCHASE_ID, replacement)).thenReturn(41L);

        save(replacement);

        var order = inOrder(stock, purchases);
        order.verify(purchases).lockStockForEdit(List.of(PRODUCT_ID));
        order.verify(purchases).findStockForEdit(PRODUCT_ID);
        order.verify(stock).registerOutbound(PRODUCT_ID, ORIGINAL_QUANTITY, null, "OUT_PURCHASE_EDIT", "purchase_item", ITEM_ID);
        order.verify(purchases).markItemRemoved(PURCHASE_ID, ITEM_ID, ACTOR, REASON);
        order.verify(purchases).insertItem(PURCHASE_ID, replacement);
        order.verify(stock).registerInbound(PRODUCT_ID, ORIGINAL_QUANTITY, NEW_COST, "IN_PURCHASE_EDIT", "purchase_item", 41L);
        assertThat(replacement.getLineNumber()).isEqualTo(12);
    }

    @Test
    void replacementCannotTakeUnitsReservedByAnActiveProforma() {
        when(purchases.findStockForEdit(PRODUCT_ID))
                .thenReturn(new PurchaseEditStock(ORIGINAL_QUANTITY, BigDecimal.valueOf(3)));

        assertThatThrownBy(() -> save(newLine())).isInstanceOfSatisfying(PurchaseApiException.class, error -> {
            assertThat(error.getCode()).isEqualTo("INSUFFICIENT_STOCK_FOR_PURCHASE_EDIT");
            assertThat(error.getMessage()).contains("3 reservadas", "9 disponibles");
        });
        verifyNoInteractions(stock);
        verify(purchases, never()).markItemRemoved(anyLong(), anyLong(), any(), any());
    }

    @Test
    void outdatedEditCannotRemoveLinesThatWereSavedAfterOpeningThePurchase() {
        Purchase edit = Purchase.builder().editReason(REASON).items(List.of(newLine())).expectedEditCount(1).build();

        assertThatThrownBy(() -> service.updatePurchase(PURCHASE_ID, edit, ACTOR))
                .isInstanceOfSatisfying(PurchaseApiException.class, error -> {
                    assertThat(error.getCode()).isEqualTo("PURCHASE_EDIT_STALE");
                    assertThat(error.getStatus()).isEqualTo(409);
                });
        verifyNoInteractions(stock, serials);
        verify(purchases, never()).updateHeaderForEdit(any(), any(), any());
    }

    @Test
    void unchangedMotorcycleIdentitiesDoNotParticipateInAStockEditForSpares() {
        PurchaseItem originalMoto = externalMotorcycle("ABC123", "VENDIDO");
        PurchaseItem retainedMoto = externalMotorcycle("abc123", null);
        saved.setItems(List.of(saved.getItems().getFirst(), originalMoto));
        when(purchases.findStockForEdit(PRODUCT_ID)).thenReturn(new PurchaseEditStock(ORIGINAL_QUANTITY, BigDecimal.ZERO));
        when(purchases.insertItem(anyLong(), any())).thenReturn(43L);

        save(retainedMoto, newLine());

        verifyNoInteractions(serials);
        verify(stock).registerInbound(PRODUCT_ID, ORIGINAL_QUANTITY, NEW_COST, "IN_PURCHASE_EDIT", "purchase_item", 43L);
    }

    @Test
    void changedMotorcycleIdentityStillRequiresTheUnitToBeAvailable() {
        PurchaseItem originalMoto = externalMotorcycle("ABC123", "VENDIDO");
        PurchaseItem changedMoto = externalMotorcycle("ABC124", null);
        saved.setItems(List.of(originalMoto));
        when(serials.countBlockedSerialUnitsByPurchaseItemId(186L)).thenReturn(1);

        assertThatThrownBy(() -> save(changedMoto)).isInstanceOfSatisfying(PurchaseApiException.class, error -> {
            assertThat(error.getCode()).isEqualTo("SERIAL_ITEM_ALREADY_USED");
            assertThat(error.getErrors()).singleElement().satisfies(field ->
                    assertThat(field.getPath()).isEqualTo("items[0].serialUnits"));
        });
        verify(serials, never()).updateInboundSerialUnit(any());
    }

    @Test
    void editCompletesAnEmptySerialLineBeforeItsPendingStockEntry() {
        PurchaseItem original = externalMotorcycle("ABC123", null);
        original.setSerialUnits(List.of());
        PurchaseItem incoming = externalMotorcycle("ABC123", null);
        incoming.getSerialUnits().getFirst().setId(null);
        saved.setItems(List.of(original));
        saved.setStockEntryStatus("PENDING");

        save(incoming);

        verify(serials).insertPendingInboundSerialUnits(original.getId(), original.getProductId(), incoming.getSerialUnits());
        verifyNoInteractions(stock);
    }

    private PurchaseItem externalMotorcycle(String vin, String status) {
        long motoId = 87L;
        when(flags.findById(motoId)).thenReturn(Optional.of(ProductFlags.builder().affectsStock(true)
                .manageBySerial(true).category("MOTOCICLETAS").build()));
        return PurchaseItem.builder().id(186L).productId(motoId).lineNumber(3)
                .unitCost(new BigDecimal("5300.00")).quantity(BigDecimal.ONE)
                .serialUnits(List.of(PurchaseSerialUnit.builder().id(10L).vin(vin).status(status)
                        .engineNumber("ENG").chassisNumber("CHASSIS").color("ROJO")
                        .yearMake(2024).duaNumber("DUA-1").duaItem(1).build())).build();
    }

    private PurchaseItem newLine() {
        return PurchaseItem.builder().productId(PRODUCT_ID).quantity(ORIGINAL_QUANTITY).unitCost(NEW_COST).build();
    }

    private void save(PurchaseItem... items) {
        Purchase edit = Purchase.builder().editReason(REASON).items(List.of(items)).build();
        service.updatePurchase(PURCHASE_ID, edit, ACTOR);
    }
}
