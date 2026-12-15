package com.paulfernandosr.possystembackend.salev2.application;

import com.paulfernandosr.possystembackend.salev2.domain.exception.InvalidSaleV2Exception;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.ProductStockMovementRepository;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.ProductStockRepository;
import com.paulfernandosr.possystembackend.salev2.domain.port.output.SaleV2Repository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.TreeMap;

@Component
@RequiredArgsConstructor
public class CounterSaleConversionSupport {
    private final JdbcClient jdbc;
    private final ProductStockRepository stock;
    private final ProductStockMovementRepository movements;

    public boolean isConverted(Long saleId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM counter_sale_sunat_combo WHERE generated_sale_id = ? AND conversion_key IS NOT NULL)")
                .param(saleId).query(Boolean.class).single();
    }

    public void assertCounterSaleAvailable(Long counterSaleId) {
        boolean linked = jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM counter_sale_sunat_combo_member m
                    JOIN counter_sale_sunat_combo c ON c.id = m.combo_id
                    WHERE m.counter_sale_id = ? AND c.generated_sale_id IS NOT NULL
                    AND c.combo_status IN ('PENDING', 'ERROR', 'ERROR_COMUNICACION', 'RECHAZADO', 'ACEPTADO'))
                """).param(counterSaleId).query(Boolean.class).single();
        if (linked) throw new InvalidSaleV2Exception("La ventanilla pertenece a una venta. Abra la venta vinculada para continuar.");
    }

    public void assertEditable(Long saleId, java.time.LocalDateTime expected, boolean requireRevision) {
        var row = jdbc.sql("SELECT sunat_status, updated_at FROM sale WHERE id = ?").param(saleId)
                .query((rs, n) -> new Object[]{rs.getString(1), rs.getTimestamp(2).toLocalDateTime()}).single();
        if (!java.util.Set.of("NO_ENVIADO", "ERROR", "RECHAZADO").contains(String.valueOf(row[0]))) {
            throw new InvalidSaleV2Exception("Consulte el resultado SUNAT del mismo comprobante antes de modificar la venta.");
        }
        if (requireRevision && (expected == null || !expected.equals(row[1]))) {
            throw new InvalidSaleV2Exception("La venta cambió. Recargue su detalle antes de guardar.");
        }
    }

    public BigDecimal originalTotal(Long saleId) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(m.counter_sale_total), 0) FROM counter_sale_sunat_combo_member m
                JOIN counter_sale_sunat_combo c ON c.id = m.combo_id WHERE c.generated_sale_id = ?
                """).param(saleId).query(BigDecimal.class).single();
    }

    // Both snapshots are read under the sale lock. Grouping avoids fictitious movements when
    // the same product is split across several source documents or lines.
    public void adjustStock(List<SaleV2Repository.SaleItemForVoid> before, List<SaleV2Repository.SaleItemForVoid> after) {
        var differences = new TreeMap<Long, BigDecimal>();
        var references = new TreeMap<Long, SaleV2Repository.SaleItemForVoid>();
        for (var item : before) {
            if (Boolean.TRUE.equals(item.getAffectsStock())) {
                differences.merge(item.getProductId(), item.getQuantity().negate(), BigDecimal::add);
                references.put(item.getProductId(), item);
            }
        }
        for (var item : after) {
            if (Boolean.TRUE.equals(item.getAffectsStock())) {
                differences.merge(item.getProductId(), item.getQuantity(), BigDecimal::add);
                references.put(item.getProductId(), item);
            }
        }
        differences.forEach((productId, difference) -> {
            if (difference.signum() == 0) return;
            var item = references.get(productId);
            BigDecimal cost = item.getUnitCostSnapshot() == null ? BigDecimal.ZERO : item.getUnitCostSnapshot();
            var balance = difference.signum() > 0 ? stock.decreaseOnHandOrFail(productId, difference)
                    : stock.increaseOnHand(productId, difference.negate());
            if (difference.signum() > 0) {
                movements.createOutEdit(productId, difference, item.getId(), cost, cost.multiply(difference), balance.getQuantityOnHand(), balance.getAverageCost());
            } else {
                movements.createInEdit(productId, difference.negate(), item.getId(), cost, cost.multiply(difference.negate()), balance.getQuantityOnHand(), balance.getAverageCost());
            }
        });
    }
}
