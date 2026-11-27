package com.paulfernandosr.possystembackend.purchase.infrastructure.adapter.input;

import com.paulfernandosr.possystembackend.common.domain.Page;
import com.paulfernandosr.possystembackend.common.domain.Pageable;
import com.paulfernandosr.possystembackend.common.infrastructure.mapper.PageMapper;
import com.paulfernandosr.possystembackend.common.infrastructure.response.SuccessResponse;
import com.paulfernandosr.possystembackend.product.infrastructure.adapter.input.ProductImagePublicUrlService;
import com.paulfernandosr.possystembackend.purchase.domain.Purchase;
import com.paulfernandosr.possystembackend.purchase.domain.PurchaseItem;
import com.paulfernandosr.possystembackend.purchase.domain.PurchaseProduct;
import com.paulfernandosr.possystembackend.purchase.domain.PurchaseProductImage;
import com.paulfernandosr.possystembackend.purchase.domain.RecoverPurchaseSerialsRequest;
import com.paulfernandosr.possystembackend.purchase.domain.port.input.RecoverPurchaseSerialsUseCase;
import com.paulfernandosr.possystembackend.purchase.domain.exception.PurchaseApiException;
import com.paulfernandosr.possystembackend.purchase.domain.port.input.CancelPurchaseUseCase;
import com.paulfernandosr.possystembackend.purchase.domain.port.input.CreatePurchaseUseCase;
import com.paulfernandosr.possystembackend.purchase.domain.port.input.GetPageOfPurchasesUseCase;
import com.paulfernandosr.possystembackend.purchase.domain.port.input.GetPurchaseDetailUseCase;
import com.paulfernandosr.possystembackend.purchase.domain.port.input.UpdatePurchaseUseCase;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@RestController
@RequestMapping("/purchases")
@RequiredArgsConstructor
public class PurchaseRestController {

    private final CreatePurchaseUseCase createPurchaseUseCase;
    private final GetPageOfPurchasesUseCase getPageOfPurchasesUseCase;
    private final GetPurchaseDetailUseCase getPurchaseDetailUseCase;
    private final CancelPurchaseUseCase cancelPurchaseUseCase;
    private final UpdatePurchaseUseCase updatePurchaseUseCase;
    private final RecoverPurchaseSerialsUseCase recoverPurchaseSerialsUseCase;
    private final ProductImagePublicUrlService imageUrlService;

    @PostMapping("/{purchaseId}/items/{itemId}/recover-serials")
    public ResponseEntity<SuccessResponse<Purchase>> recoverSerials(@PathVariable Long purchaseId,@PathVariable Long itemId,
            @RequestBody RecoverPurchaseSerialsRequest request,org.springframework.security.core.Authentication authentication) {
        if(authentication==null || !authentication.isAuthenticated()) {
            throw new PurchaseApiException(401,"UNAUTHENTICATED","Debe iniciar sesión para recuperar series.");
        }
        if(authentication.getAuthorities().stream().noneMatch(a->"MANAGE_PURSCHASES".equals(a.getAuthority()))) {
            throw new PurchaseApiException(403,"PURCHASE_RECOVERY_FORBIDDEN","No tiene permiso para administrar compras.");
        }
        Purchase result=recoverPurchaseSerialsUseCase.recoverSerials(purchaseId,itemId,request,authentication.getName());
        enrichProductImages(result);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(SuccessResponse.ok(result));
    }

    // POST /purchases
    @PostMapping
    public ResponseEntity<SuccessResponse<Purchase>> createPurchase(
            @Valid @RequestBody Purchase purchase,
            Principal principal
    ) {
        String username = principal != null ? principal.getName() : null;
        Purchase created = createPurchaseUseCase.createPurchase(purchase, username);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(SuccessResponse.created(created));
    }

    // GET /purchases
    @GetMapping
    public ResponseEntity<SuccessResponse<Page<Purchase>>> getPageOfPurchases(
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        Page<Purchase> purchases = getPageOfPurchasesUseCase.getPageOfPurchases(query, new Pageable(page, size));
        return ResponseEntity.ok(SuccessResponse.ok(purchases));
    }

    // GET /purchases/{purchaseId}
    @GetMapping("/{purchaseId}")
    public ResponseEntity<SuccessResponse<Purchase>> getPurchaseDetail(
            @PathVariable Long purchaseId
    ) {
        Purchase purchase = getPurchaseDetailUseCase.getPurchaseById(purchaseId);
        enrichProductImages(purchase);
        return ResponseEntity.ok(SuccessResponse.ok(purchase));
    }


    // PUT /purchases/{purchaseId}
    @PutMapping("/{purchaseId}")
    public ResponseEntity<SuccessResponse<Purchase>> updatePurchase(
            @PathVariable Long purchaseId,
            @Valid @RequestBody Purchase purchase,
            Principal principal
    ) {
        String username = principal != null ? principal.getName() : null;
        Purchase updated = updatePurchaseUseCase.updatePurchase(purchaseId, purchase, username);
        enrichProductImages(updated);
        return ResponseEntity.ok(SuccessResponse.ok(updated));
    }

    // PUT /purchases/{purchaseId}/cancel
    @PutMapping("/{purchaseId}/cancel")
    public ResponseEntity<Void> cancelPurchase(
            @PathVariable Long purchaseId,
            Principal principal
    ) {
        String username = principal != null ? principal.getName() : null;
        cancelPurchaseUseCase.cancelPurchaseById(purchaseId, username);
        return ResponseEntity.noContent().build();
    }


    private void enrichProductImages(Page<Purchase> purchases) {
        if (purchases == null || purchases.getContent() == null) {
            return;
        }

        for (Purchase purchase : purchases.getContent()) {
            enrichProductImages(purchase);
        }
    }

    private void enrichProductImages(Purchase purchase) {
        if (purchase == null || purchase.getItems() == null) {
            return;
        }

        for (PurchaseItem item : purchase.getItems()) {
            if (item == null) {
                continue;
            }

            PurchaseProduct product = item.getProduct();
            if (product == null || product.getImages() == null) {
                continue;
            }

            for (PurchaseProductImage image : product.getImages()) {
                if (image == null) {
                    continue;
                }

                image.setImageUrl(
                        imageUrlService.toPublicUrl(image.getImageUrl())
                );
            }
        }
    }
}
