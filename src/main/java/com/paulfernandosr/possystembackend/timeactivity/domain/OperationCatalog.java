package com.paulfernandosr.possystembackend.timeactivity.domain;

import java.util.List;
import java.util.Optional;

/** Explicit, reviewed HTTP operations. Reads, previews, printing and external links are excluded. */
public final class OperationCatalog {
    private OperationCatalog() {}
    public record Entry(String kind, String module, String permission, String method, String path, String idGetter) {}
    public static final List<Entry> ENTRIES = List.of(
        new Entry("SALE", "/sales", "MANAGE_SALES_LIST", "POST", "/sales/v2", "getSaleId"),
        new Entry("PROFORMA", "/proformas", "MANAGE_PROFORMAS_LIST", "POST", "/proformas/v2", "getId"),
        new Entry("PROFORMA_UPDATE", "/proformas", "MANAGE_PROFORMAS_LIST", "PUT", "/proformas/v2/[0-9]+", "getId"),
        new Entry("PURCHASE", "/purchases", "MANAGE_PURSCHASES", "POST", "/purchases", "getId"),
        new Entry("PURCHASE_UPDATE", "/purchases", "MANAGE_PURSCHASES", "PUT", "/purchases/[0-9]+", "getId"),
        new Entry("STOCK_ADJUSTMENT", "/kardex", "MANAGE_KARDEX", "POST", "/products/[0-9]+/stock-adjustments", "getAdjustmentId"),
        new Entry("COUNTER_SALE", "/counter-sales", "MANAGE_COUNTER_SALES_LIST", "POST", "/counter-sales", "getCounterSaleId"),
        new Entry("CONTRACT", "/contracts", "MANAGE_CONTRACTS_LIST", "POST", "/contracts", "getContractId"),
        new Entry("CONTRACT_UPDATE", "/contracts", "MANAGE_CONTRACTS_LIST", "PUT", "/contracts/[0-9]+", "getContractId"),
        new Entry("CONTRACT_PAYMENT", "/contracts", "MANAGE_CONTRACTS_LIST", "POST", "/contracts/[0-9]+/installments/[0-9]+/payments", "getArId"),
        new Entry("GUIDE", "/guide-remissions", "MANAGE_GUIDE_REMISSIONS_LIST", "POST", "/guide-remissions(?:/submit)?", "guide"),
        new Entry("GUIDE_UPDATE", "/guide-remissions", "MANAGE_GUIDE_REMISSIONS_LIST", "PUT", "/guide-remissions/[^/]+/[^/]+", "guide"),
        new Entry("CUSTOMER", "/customers", "MANAGE_CUSTOMERS", "POST", "/customers", "getId"),
        new Entry("CUSTOMER_UPDATE", "/customers", "MANAGE_CUSTOMERS", "PUT", "/customers/[0-9]+", "getId"),
        new Entry("RECEIVABLE_PAYMENT", "/accounts-receivable", "MANAGE_ACCOUNTS_RECEIVABLE", "POST", "/accounts-receivable/[0-9]+/payments", "getPaymentId"),
        new Entry("CASH_OPEN", "/cash-registers", "MANAGE_CASH_REGISTER", "POST", "/sales/sessions", "none"),
        new Entry("CASH_CLOSE", "/cash-registers", "MANAGE_CASH_REGISTER", "PATCH", "/sales/sessions/[0-9]+", "none")
    );
    public static Optional<Entry> match(String method, String path) {
        return ENTRIES.stream().filter(e -> e.method().equals(method) && path.matches(e.path())).findFirst();
    }
    public static Optional<Entry> kind(String kind) { return ENTRIES.stream().filter(e -> e.kind().equals(kind)).findFirst(); }
}
