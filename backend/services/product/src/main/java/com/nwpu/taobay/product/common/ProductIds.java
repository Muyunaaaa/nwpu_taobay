package com.nwpu.taobay.product.common;

import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ProductIds {
    private final ProductLeafClient leaf;

    public ProductIds(ProductLeafClient leaf) {
        this.leaf = leaf;
    }

    public String next(String kind) {
        String key =
                switch (kind) {
                    case "category" -> "product_category";
                    case "attr" -> "product_attr";
                    case "brand" -> "product_brand";
                    default -> throw new IllegalArgumentException("Unknown product ID kind");
                };
        try {
            return ProductActor.id(leaf.next(key));
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Leaf unavailable");
        }
    }
}
