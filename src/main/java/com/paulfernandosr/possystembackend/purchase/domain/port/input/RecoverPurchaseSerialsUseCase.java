package com.paulfernandosr.possystembackend.purchase.domain.port.input;

import com.paulfernandosr.possystembackend.purchase.domain.Purchase;
import com.paulfernandosr.possystembackend.purchase.domain.RecoverPurchaseSerialsRequest;

public interface RecoverPurchaseSerialsUseCase {
    Purchase recoverSerials(Long purchaseId, Long itemId, RecoverPurchaseSerialsRequest request, String username);
}
