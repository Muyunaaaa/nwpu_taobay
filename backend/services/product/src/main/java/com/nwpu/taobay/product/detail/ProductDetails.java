package com.nwpu.taobay.product.detail;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

interface ProductDetails {
    Optional<Detail> findPublished(long spuId);

    record Detail(String spuId, String name, String description, Images images, List<Sku> skus) {}

    record Images(String main, List<String> details, List<String> thumbnails) {}

    record Sku(String skuId, Map<String, String> specs, BigDecimal price, int availableStock) {}
}
