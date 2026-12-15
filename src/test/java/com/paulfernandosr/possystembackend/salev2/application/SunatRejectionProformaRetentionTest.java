package com.paulfernandosr.possystembackend.salev2.application;

import com.paulfernandosr.possystembackend.proformav2.domain.port.output.ProformaItemRepository;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.*;
import com.paulfernandosr.possystembackend.salev2.domain.model.StockMovementBalance;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SunatRejectionProformaRetentionTest {
    @Test @SuppressWarnings({"unchecked","rawtypes"})
    void returnsStockOnceAndKeepsTheConvertedProformaAndItsHistory() throws Exception {
        var jdbc=mock(JdbcClient.class); var statement=mock(JdbcClient.StatementSpec.class, RETURNS_SELF);
        when(jdbc.sql(anyString())).thenReturn(statement);
        var count=mock(JdbcClient.MappedQuerySpec.class); when(statement.query(Long.class)).thenReturn(count);
        when(count.single()).thenReturn(0L);
        var rs=mock(ResultSet.class); when(rs.getLong("id")).thenReturn(7042L);
        when(rs.getObject("source_proforma_id")).thenReturn(3157L);
        when(statement.query(any(RowMapper.class))).thenAnswer(call -> {
            var result=mock(JdbcClient.MappedQuerySpec.class);
            var mapped=((RowMapper)call.getArgument(0)).mapRow(rs,0);
            when(result.optional()).thenReturn(Optional.of(mapped));
            return result;
        });
        var sales=mock(SaleV2Repository.class); var stock=mock(ProductStockRepository.class);
        var movements=mock(ProductStockMovementRepository.class); var serials=mock(ProductSerialUnitRepository.class);
        var proformas=mock(ProformaItemRepository.class);
        when(sales.findItemsBySaleId(7042L)).thenReturn(List.of(SaleV2Repository.SaleItemForVoid.builder()
            .id(100L).productId(10L).affectsStock(true).lineKind("OBSEQUIO").quantity(new BigDecimal("2")).build()));
        when(serials.lockBySaleItemIds(any())).thenReturn(List.of());
        when(proformas.findByProformaId(3157L)).thenReturn(List.of());
        when(movements.existsOutboundSaleItem(100L)).thenReturn(true);
        Set<Long> returned=new HashSet<>(); when(movements.existsInReturnSaleItem(100L)).thenAnswer(c -> returned.contains(100L));
        doAnswer(c -> {returned.add(100L); return null;}).when(movements).createInReturn(any(),any(),any(),any(),any(),any(),any());
        when(stock.increaseOnHand(10L,new BigDecimal("2"))).thenReturn(StockMovementBalance.builder()
            .quantityOnHand(BigDecimal.TEN).averageCost(BigDecimal.ONE).build());
        var service=new SunatDefinitiveRejectionReleaseService(jdbc,sales,stock,movements,serials,proformas,mock(CounterSaleConversionSupport.class));
        service.release(7042L,"3283"); service.release(7042L,"3283");
        verify(stock,times(1)).increaseOnHand(10L,new BigDecimal("2"));
        verify(movements,times(1)).createInReturn(any(),any(),any(),any(),any(),any(),any());
        verify(sales,times(2)).markAsVoided(eq(7042L),contains("RECHAZO DEFINITIVO"));
        verify(statement,never()).update(); // No UPDATE proforma ni eliminación de vínculos.
        assertThat(returned).containsExactly(100L);
    }
}
