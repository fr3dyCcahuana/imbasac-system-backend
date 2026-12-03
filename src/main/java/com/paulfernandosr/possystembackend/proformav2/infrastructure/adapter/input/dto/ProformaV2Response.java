package com.paulfernandosr.possystembackend.proformav2.infrastructure.adapter.input.dto;

import com.paulfernandosr.possystembackend.salev2.domain.model.LineKind;
import lombok.*;

import java.math.BigDecimal;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProformaV2Response {
    private Long id;
    private Long stationId;
    private Long createdBy;
    private String createdByUsername;
    private String createdByFirstName;
    private String createdByLastName;
    private Long createdByRoleId;
    private String createdByRoleName;
    private String series;
    private Long number;
    private String issueDate;

    private String taxStatus;
    private BigDecimal igvRate;
    private Boolean igvIncluded;
    private BigDecimal igvAmount;

    private Character priceList;
    private String currency;

    private Long customerId;
    private String customerDocType;
    private String customerDocNumber;
    private String customerName;
    private String customerAddress;

    private String customerUbigeo;
    private String customerDepartment;
    private String customerProvince;
    private String customerDistrict;

    private String paymentType;
    private Integer creditDays;
    private String dueDate;

    private com.paulfernandosr.possystembackend.salev2.domain.model.FiscalGiftContext giftContext;
    private String notes;

    private BigDecimal subtotal;
    private BigDecimal discountTotal;
    private BigDecimal total;

    private String status;

    private Long convertedSaleId;
    private String convertedAt;
    private Long convertedBy;

    private List<Item> items;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Item {
        private Long id;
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
        private String warehouseLocation;

        /**
         * Stock real actual en almacén. Este valor no incluye la cantidad de la proforma;
         * el frontend debe sumar quantity para calcular el máximo editable si corresponde.
         */
        private BigDecimal stockAvailable;
    }
}
