package com.nwpu.taobay.product.detail;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ProductDetailController {
    private final ProductDetails products;

    ProductDetailController(ProductDetails products) {
        this.products = products;
    }

    @GetMapping("/mall4cloud_product/ua/spu/prod_info")
    ProductDetails.Detail detail(@RequestParam("spuId") long spuId) {
        if (spuId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return products.findPublished(spuId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
