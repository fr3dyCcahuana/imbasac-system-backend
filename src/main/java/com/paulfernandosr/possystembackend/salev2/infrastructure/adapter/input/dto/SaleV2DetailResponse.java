package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SaleV2DetailResponse {

    private Long saleId;
    private Boolean convertedFromCounterSale;
    private BigDecimal originalCounterSaleTotal;
    private BigDecimal reconciliationDifference;

    private Long stationId;
    private Long saleSessionId;
    private Long createdBy;
    private SaleV2UserInfoResponse createdByUser;

    private String docType;
    private String series;
    private Long number;
    private LocalDate issueDate;

    private String currency;
    private BigDecimal exchangeRate;

    private String priceList;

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
    private String taxStatus;
    private String taxReason;
    private BigDecimal igvRate;
    private Boolean igvIncluded;

    private String paymentType;
    private Integer creditDays;
    private LocalDate dueDate;

    private BigDecimal subtotal;
    private BigDecimal discountTotal;
    private BigDecimal igvAmount;
    private BigDecimal total;

    private BigDecimal giftCostTotal;

    private String notes;
    private String status;

    private Long contractId;

    private SaleV2ReferenceResponse reference;
    private SaleV2SunatInfoResponse sunat;
    private SaleV2EditInfoResponse edit;
    private SaleV2RelationInfoResponse relation;
    private SaleV2CreditNoteInfoResponse creditNote;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    private List<SaleV2ItemResponse> items;

    private SaleV2PaymentResponse payment;

    private AccountsReceivableInfoResponse receivable;
    private List<AccountsReceivablePaymentInfo> receivablePayments;
    private List<SaleV2CounterSaleAssociationResponse> counterSaleAssociations;
}
