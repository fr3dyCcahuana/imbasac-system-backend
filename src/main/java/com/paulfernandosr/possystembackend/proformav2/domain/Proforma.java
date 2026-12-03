package com.paulfernandosr.possystembackend.proformav2.domain;

import com.paulfernandosr.possystembackend.proformav2.domain.model.ProformaStatus;
import com.paulfernandosr.possystembackend.salev2.domain.model.PaymentType;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Proforma {
    private Long id;

    private Long stationId;
    private Long createdBy;

    private String series;
    private Long number;
    private LocalDate issueDate;

    private Character priceList; // A/B/C/D
    private String currency;     // PEN/USD

    private Long customerId;
    private String customerDocType;
    private String customerDocNumber;
    private String customerName;
    private String customerAddress;

    private String customerUbigeo;
    private String customerDepartment;
    private String customerProvince;
    private String customerDistrict;

    private com.paulfernandosr.possystembackend.salev2.domain.model.FiscalGiftContext giftContext;
    private String notes;

    private PaymentType paymentType;
    private Integer creditDays;
    private LocalDate dueDate;

    private BigDecimal subtotal;
    private BigDecimal discountTotal;
    private BigDecimal total;
    private String taxStatus;      // GRAVADA | NO_GRAVADA
    private BigDecimal igvRate;   // 18.00
    private BigDecimal igvAmount; // taxTotal
    private Boolean igvIncluded;
    private ProformaStatus status;
    private Long convertedSaleId;
    private LocalDateTime convertedAt;
    private Long convertedBy;
    private String cashierUsername;
    private String cashierFirstName;
    private String cashierLastName;
    private Long cashierRoleId;
    private String cashierRoleName;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
