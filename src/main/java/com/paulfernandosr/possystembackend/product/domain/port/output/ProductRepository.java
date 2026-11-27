package com.paulfernandosr.possystembackend.product.domain.port.output;

import com.paulfernandosr.possystembackend.common.domain.Page;
import com.paulfernandosr.possystembackend.common.domain.Pageable;
import com.paulfernandosr.possystembackend.product.domain.Product;

import java.util.Collection;
import java.util.Optional;

public interface ProductRepository {

    Product create(Product product);

    Page<Product> findPage(
            String query,
            String brand,
            String model,
            String category,
            String stock,
            String images,
            Pageable pageable
    );

    Optional<Product> findById(Long productId);

    Optional<Product> findByIdForUpdate(Long productId);

    boolean codeInUse(String code, Long excludedProductId);

    Collection<Product> findByIdIn(Collection<Long> productIds);

    Collection<Product> findBySkuIn(Collection<String> skus);

    void updateById(Long productId, Product product);
}
