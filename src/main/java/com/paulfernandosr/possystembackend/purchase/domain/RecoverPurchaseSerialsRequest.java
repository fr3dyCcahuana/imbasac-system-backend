package com.paulfernandosr.possystembackend.purchase.domain;

import java.math.BigDecimal;
import java.util.List;

/** Explicit recovery of missing identities; never changes purchased quantity or financial values. */
public record RecoverPurchaseSerialsRequest(String reason, BigDecimal expectedQuantity, List<PurchaseSerialUnit> serialUnits) {}
