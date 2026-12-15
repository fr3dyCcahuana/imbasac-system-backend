package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.paulfernandosr.possystembackend.salev2.domain.model.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SaleV2AdminEditRequest {
    private java.time.LocalDateTime expectedUpdatedAt;

    private LocalDate issueDate;

    private PriceList priceList;

    private Long customerId;
    private String customerDocType;
    private String customerDocNumber;
    private String customerName;
    private String customerAddress;

    /**
     * Snapshot opcional de ubicación del cliente para edición antes de SUNAT.
     * Si no se envía y no cambia cliente/dirección, se conserva el snapshot anterior.
     */
    private String customerUbigeo;
    private String customerDepartment;
    private String customerProvince;
    private String customerDistrict;

    private FiscalGiftContext giftContext;
    private TaxStatus taxStatus;
    private String taxReason;
    private BigDecimal igvRate;
    private Boolean igvIncluded;

    private PaymentType paymentType;
    private Integer creditDays;
    private LocalDate dueDate;

    private String notes;
    private String editReason;

    private List<Item> items;
    private Payment payment;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Item {
        private Long productId;
        private BigDecimal quantity;
        private BigDecimal discountPercent;
        private LineKind lineKind;
        private String giftReason;
        private BigDecimal giftReferenceUnitValue;
        private BigDecimal unitPriceOverride;
        private List<Long> serialUnitIds;

        /**
         * Uso interno para composicion SUNAT con ventanilla.
         * Las lineas de ventanilla ya descontaron stock al registrarse como counter_sale.
         */
        @JsonIgnore
        private Boolean stockAlreadyDiscounted;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Payment {
        private PaymentMethod method;
    }
}
