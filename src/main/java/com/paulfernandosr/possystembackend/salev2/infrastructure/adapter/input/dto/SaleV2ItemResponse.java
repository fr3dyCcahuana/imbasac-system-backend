package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SaleV2ItemResponse {
    private Long saleItemId;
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

    private String lineKind;
    private String giftReason;
    private BigDecimal giftReferenceUnitValue;
    private String giftAffectationCode;

    private Boolean facturableSunat;
    private Boolean affectsStock;
    private Boolean stockReturnable;
    private Boolean visibleInDocument;

    private BigDecimal unitCostSnapshot;
    private BigDecimal totalCostSnapshot;

    private BigDecimal revenueTotal;
    private String productCategory;

    private Long serialUnitId;
    private String serialUnitStatus;

    private LocalDateTime createdAt;

    private SaleV2ItemCreditNoteInfoResponse creditNote;

    private VehicleDetailsResponse vehicleDetails;
}
