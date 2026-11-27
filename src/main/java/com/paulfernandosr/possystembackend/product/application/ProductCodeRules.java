package com.paulfernandosr.possystembackend.product.application;

import com.paulfernandosr.possystembackend.product.domain.Product;
import com.paulfernandosr.possystembackend.product.domain.exception.ProductWriteException;
import com.paulfernandosr.possystembackend.product.domain.port.output.ProductRepository;

final class ProductCodeRules {
    private ProductCodeRules() { }

    static void assertAvailable(ProductRepository repository, String code, Long excludedId) {
        if (repository.codeInUse(code, excludedId)) {
            throw new ProductWriteException(409, "DUPLICATE_PRODUCT_CODE", "El código ya está usado por otro producto como SKU, código de barras o código de fábrica. Elige uno diferente.");
        }
    }

    static void normalizeAndValidate(Product product) {
        if (product == null) throw new ProductWriteException(422, "INVALID_PRODUCT", "Los datos del producto son obligatorios.");
        String sku = product.getSku() == null ? "" : product.getSku().trim();
        if (sku.isEmpty()) throw new ProductWriteException(422, "PRODUCT_CODE_REQUIRED", "El código del producto es obligatorio.");
        validateCode(sku);
        product.setSku(sku);
        String type = product.getProductType() == null ? "" : product.getProductType().trim().toUpperCase(java.util.Locale.ROOT);
        if (!"BIEN".equals(type) && !"SERVICIO".equals(type)) {
            throw new ProductWriteException(422, "INVALID_PRODUCT_TYPE", "Elige un tipo de producto válido: bien o servicio.");
        }
        product.setProductType(type);
        if ("BIEN".equals(type)) {
            product.setBarcode(sku);
            product.setFactoryCode(sku);
        } else {
            if (product.getBarcode() != null) validateCode(product.getBarcode());
            if (product.getFactoryCode() != null) validateCode(product.getFactoryCode());
        }
    }

    private static void validateCode(String value) {
        if (value.length() > 100) throw new ProductWriteException(422, "PRODUCT_CODE_TOO_LONG", "El código admite hasta 100 caracteres.");
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new ProductWriteException(422, "PRODUCT_CODE_INVALID", "El código no debe contener saltos de línea, tabulaciones ni caracteres de control.");
        }
    }
}
