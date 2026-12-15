package com.paulfernandosr.possystembackend.purchase.domain;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Purchase {

    private Long id;

    // Documento
    private String documentType;
    private String documentSeries;
    private String documentNumber;

    private LocalDate issueDate;
    private LocalDate entryDate;
    private LocalDate dueDate;

    // Moneda y forma de pago
    private String currency;                  // PEN, USD, etc.
    private BigDecimal exchangeRate;         // Tipo de cambio

    private String paymentType;              // CONTADO / CREDITO
    private Integer creditDays;

    // Proveedor
    private String supplierRuc;
    private String supplierBusinessName;
    private String supplierAddress;

    // IGV, descuentos, flete
    private BigDecimal igvRate;              // %
    private Boolean igvIncluded;
    private Boolean applyIgvToCost;

    private String discountType;             // PORCENTAJE / MONTO / null
    private BigDecimal discountValue;

    private BigDecimal freightAmount;
    private BigDecimal perceptionAmount;

    // Totales
    private BigDecimal subtotal;             // Base imponible
    private BigDecimal igvAmount;
    private BigDecimal total;

    private String status;                   // REGISTRADA / ANULADA
    private String notes;

    private String stockEntryStatus;          // PENDING / LOADED
    private LocalDateTime stockLoadedAt;
    private String stockLoadedBy;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // Auditoría (usuario)
    private String createdBy;
    private String updatedBy;

    private String deliveryGuideSeries;
    private String deliveryGuideNumber;
    private String deliveryGuideCompany;

    private PurchaseSummary summary;

    // Auditoría de edición
    private String editReason;
    private String editStatus;
    private Integer editCount;
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private Integer expectedEditCount;
    private LocalDateTime lastEditedAt;
    private String lastEditedBy;
    private String lastEditReason;

    // Detalle
    private List<PurchaseItem> items;
}
