package com.nwpu.taobay.product.detail;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!product-db")
class DemoProductDetails implements ProductDetails {
    private final Map<Long, Detail> publishedProducts;

    DemoProductDetails(@Value("${taobay.product.demo-data:false}") boolean demoData) {
        publishedProducts = demoData ? Map.of(1001L, demoProduct()) : Map.of();
    }

    @Override
    public Optional<Detail> findPublished(long spuId) {
        return Optional.ofNullable(publishedProducts.get(spuId));
    }

    private static Detail demoProduct() {
        var images = new Images(
                "https://example.invalid/products/1001/main.jpg",
                List.of("https://example.invalid/products/1001/detail.jpg"),
                List.of("https://example.invalid/products/1001/thumbnail.jpg"));
        var variants = List.of(
                new Sku("100101", Map.of("color", "Black", "size", "M"), new BigDecimal("59.90"), 12),
                new Sku("100102", Map.of("color", "Black", "size", "L"), new BigDecimal("59.90"), 0));
        return new Detail("1001", "Cotton T-shirt", "100% cotton", images, variants);
    }
}
