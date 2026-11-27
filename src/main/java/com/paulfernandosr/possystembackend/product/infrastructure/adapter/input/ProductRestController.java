package com.paulfernandosr.possystembackend.product.infrastructure.adapter.input;

import com.paulfernandosr.possystembackend.common.domain.Page;
import com.paulfernandosr.possystembackend.common.domain.Pageable;
import com.paulfernandosr.possystembackend.common.infrastructure.mapper.PageMapper;
import com.paulfernandosr.possystembackend.common.infrastructure.response.SuccessResponse;
import com.paulfernandosr.possystembackend.product.domain.Product;
import com.paulfernandosr.possystembackend.product.domain.ProductSalesDetail;
import com.paulfernandosr.possystembackend.product.domain.port.input.*;
import com.paulfernandosr.possystembackend.product.infrastructure.adapter.input.dto.ProductStockValidationDto;
import com.paulfernandosr.possystembackend.product.infrastructure.adapter.input.dto.ValidateStockRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.Collection;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import com.paulfernandosr.possystembackend.product.domain.exception.ProductWriteException;
import com.paulfernandosr.possystembackend.product.domain.exception.InvalidProductException;
import com.paulfernandosr.possystembackend.product.domain.exception.ProductNotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

@RestController
@Slf4j
@RequiredArgsConstructor
@RequestMapping("/products")
public class ProductRestController {

    private final CreateNewProductUseCase createNewProductUseCase;
    private final GetPageOfProductsUseCase getPageOfProductsUseCase;
    private final GetProductInfoUseCase getProductInfoUseCase;
    private final UpdateProductInfoUseCase updateProductInfoUseCase;
    private final GetProductSalesDetailPageUseCase getProductSalesDetailPageUseCase;
    private final ValidateProductStockUseCase validateProductStockUseCase;
    private final ProductImagePublicUrlService imageUrlService;
    // POST /products
    @PostMapping
    public ResponseEntity<SuccessResponse<Product>> createNewProduct(
            @Valid @RequestBody Product product, Authentication authentication
    ) {
        requireProductManagement(authentication);
        Product createdProduct = executeProductWrite(() -> createNewProductUseCase.createNewProduct(product));

        // Opcional: Location header con la URL del recurso creado
        URI location = URI.create("/products/" + createdProduct.getId());

        return ResponseEntity
                .created(location) // HTTP 201 + Location
                .body(SuccessResponse.ok(createdProduct));
    }

    // GET /products?query=&page=0&size=10
    @GetMapping
    public ResponseEntity<SuccessResponse<Collection<Product>>> getPageOfProducts(
            @RequestParam(defaultValue = "") String query,

            @RequestParam(required = false) String brand,
            @RequestParam(required = false) String model,
            @RequestParam(required = false) String category,

            // ALL | IN | OUT
            @RequestParam(defaultValue = "ALL") String stock,

            // ALL | WITH | WITHOUT
            @RequestParam(defaultValue = "ALL") String images,

            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        Page<Product> pageOfProducts = getPageOfProductsUseCase.getPageOfProducts(
                query, brand, model, category, stock, images, new Pageable(page, size)
        );

        for (Product p : pageOfProducts.getContent()) {
            imageUrlService.enrich(p.getImages());
        }

        SuccessResponse.Metadata metadata = PageMapper.mapPage(pageOfProducts);
        return ResponseEntity.ok(SuccessResponse.ok(pageOfProducts.getContent(), metadata));
    }

    // GET /products/{productId}
    @GetMapping("/{productId}")
    public ResponseEntity<SuccessResponse<Product>> getProductInfo(@PathVariable Long productId) {
        Product product = getProductInfoUseCase.getProductInfoById(productId);
        imageUrlService.enrich(product.getImages());
        return ResponseEntity.ok(SuccessResponse.ok(product));
    }

    // PUT /products/{productId}
    @PutMapping("/{productId}")
    public ResponseEntity<Void> updateProductInfo(
            @PathVariable Long productId,
            @Valid @RequestBody Product product, Authentication authentication
    ) {
        requireProductManagement(authentication);
        executeProductWrite(() -> { updateProductInfoUseCase.updateProductInfoById(productId, product); return null; });
        return ResponseEntity.noContent().build();
    }

    private static void requireProductManagement(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken) {
            throw new ProductWriteException(401, "UNAUTHENTICATED", "Debes iniciar sesión para guardar productos.");
        }
        if (authentication.getAuthorities().stream().noneMatch(a -> "MANAGE_PRODUCTS".equals(a.getAuthority()))) {
            throw new ProductWriteException(403, "PRODUCT_WRITE_FORBIDDEN", "No tienes permiso para administrar productos.");
        }
    }

    private static <T> T executeProductWrite(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (ProductWriteException | InvalidProductException | ProductNotFoundException
                 | DataIntegrityViolationException | PessimisticLockingFailureException expected) {
            throw expected;
        } catch (RuntimeException unexpected) {
            log.error("No se pudo completar el guardado del producto", unexpected);
            throw new ProductWriteException(500, "PRODUCT_OPERATION_UNCONFIRMED", "No se pudo confirmar la operación. Consulta el estado guardado antes de volver a intentarlo.");
        }
    }

    @GetMapping("/sales-detail")
    public ResponseEntity<SuccessResponse<Collection<ProductSalesDetail>>> getSalesDetailPage(
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "") String subQuery,
            @RequestParam(defaultValue = "") String brand,
            @RequestParam(defaultValue = "") String category,
            @RequestParam(defaultValue = "false") boolean onlyWithStock,
            @RequestParam(defaultValue = "A") String priceList,
            @RequestParam(defaultValue = "PROFORMA") String context,
            @RequestParam(required = false) Long sourceProformaNumber,
            @RequestParam(required = false) Long sourceProformaId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size
    ) {
        Long resolvedSourceProformaNumber = resolveSourceProformaNumber(sourceProformaNumber, sourceProformaId);
        Page<ProductSalesDetail> result = getProductSalesDetailPageUseCase.getPage(
                query,
                subQuery,
                brand,
                category,
                onlyWithStock,
                priceList,
                context,
                resolvedSourceProformaNumber,
                new Pageable(page, size)
        );

        for (ProductSalesDetail item : result.getContent()) {
            imageUrlService.enrich(item.getImages());
        }

        SuccessResponse.Metadata metadata = PageMapper.mapPage(result);
        return ResponseEntity.ok(SuccessResponse.ok(result.getContent(), metadata));
    }

    @PostMapping("/sales-detail/validate")
    public ResponseEntity<SuccessResponse<Collection<ProductStockValidationDto>>> validateStockByIds(
            @Valid @RequestBody ValidateStockRequest req
    ) {
        boolean includeSerials = Boolean.TRUE.equals(req.getIncludeSerialUnits());
        int serialLimit = (req.getSerialLimit() == null || req.getSerialLimit() <= 0) ? 50 : req.getSerialLimit();
        Long sourceProformaNumber = resolveSourceProformaNumber(req.getSourceProformaNumber(), req.getSourceProformaId());

        Collection<ProductStockValidationDto> result =
                validateProductStockUseCase.validate(req.getIds(), includeSerials, serialLimit, sourceProformaNumber);

        return ResponseEntity.ok(SuccessResponse.ok(result));
    }

    private Long resolveSourceProformaNumber(Long sourceProformaNumber, Long sourceProformaId) {
        return sourceProformaNumber != null ? sourceProformaNumber : sourceProformaId;
    }
}
