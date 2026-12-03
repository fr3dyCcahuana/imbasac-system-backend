package com.paulfernandosr.possystembackend.proformav2.domain;

import com.paulfernandosr.possystembackend.salev2.domain.model.LineKind;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProformaItem {
    private Long id;
    private Long proformaId;
    private Integer lineNumber;

    private Long productId;
    private String sku;
    private String description;
    private String presentation;
    private BigDecimal factor;

    private BigDecimal quantity;
    private BigDecimal unitPrice;

    private BigDecimal discountPercent;
    private BigDecimal discountAmount;
    private BigDecimal lineSubtotal;
    private LineKind lineKind;
    private String giftReason;
    private BigDecimal giftReferenceUnitValue;

    private Boolean facturableSunat;
    private Boolean affectsStock;

    private LocalDateTime createdAt;
    private String warehouseLocation;

    /**
     * Stock real actual del producto en almacén al momento de consultar la proforma.
     * Para productos serializados se calcula contando unidades EN_ALMACEN.
     * Para productos no serializados se toma desde product_stock.quantity_on_hand.
     */
    private BigDecimal stockAvailable;
}
