package com.paulfernandosr.possystembackend.salev2.application;

import com.paulfernandosr.possystembackend.salev2.domain.model.StockMovementBalance;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.math.BigDecimal;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class CounterSaleConversionStockTest {
    private final ProductStockRepository stock = mock(ProductStockRepository.class);
    private final ProductStockMovementRepository movements = mock(ProductStockMovementRepository.class);
    private final CounterSaleConversionSupport support = new CounterSaleConversionSupport(mock(JdbcClient.class), stock, movements);

    private SaleV2Repository.SaleItemForVoid item(long product, String quantity) {
        return SaleV2Repository.SaleItemForVoid.builder().id(product).productId(product)
                .quantity(new BigDecimal(quantity)).affectsStock(true).unitCostSnapshot(BigDecimal.ONE).build();
    }

    @Test void partialReturnThenUnchangedSaveMovesOnlyTwoUnits() {
        when(stock.increaseOnHand(anyLong(), any())).thenReturn(StockMovementBalance.builder().quantityOnHand(BigDecimal.TEN).averageCost(BigDecimal.ONE).build());
        support.adjustStock(List.of(item(1, "5")), List.of(item(1, "3")));
        support.adjustStock(List.of(item(1, "3")), List.of(item(1, "3")));
        verify(stock).increaseOnHand(1L, new BigDecimal("2"));
        verify(stock, never()).decreaseOnHandOrFail(anyLong(), any());
        verify(movements).createInEdit(eq(1L), eq(new BigDecimal("2")), anyLong(), any(), any(), any(), any());
        verifyNoMoreInteractions(stock, movements);
    }

    @Test void combinesDuplicateSourceLinesAndDiscountsOnlyAddedProducts() {
        when(stock.decreaseOnHandOrFail(anyLong(), any())).thenReturn(StockMovementBalance.builder().quantityOnHand(BigDecimal.TEN).averageCost(BigDecimal.ONE).build());
        support.adjustStock(List.of(item(1, "2"), item(1, "3")), List.of(item(1, "5"), item(2, "4")));
        verify(stock).decreaseOnHandOrFail(2L, new BigDecimal("4"));
        verify(movements).createOutEdit(eq(2L), eq(new BigDecimal("4")), anyLong(), any(), any(), any(), any());
        verifyNoMoreInteractions(stock, movements);
    }

    @Test void deletingAProductReturnsItsRemainingQuantity() {
        when(stock.increaseOnHand(anyLong(), any())).thenReturn(StockMovementBalance.builder().quantityOnHand(BigDecimal.TEN).averageCost(BigDecimal.ONE).build());
        support.adjustStock(List.of(item(1, "3")), List.of());
        verify(stock).increaseOnHand(1L, new BigDecimal("3"));
    }
}
