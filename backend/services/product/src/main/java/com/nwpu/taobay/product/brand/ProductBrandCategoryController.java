package com.nwpu.taobay.product.brand;

import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductPlatformAccess;
import com.nwpu.taobay.product.common.ProductRealm;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("product-db")
class ProductBrandCategoryController {
    private static final String PATH = "/mall4cloud_product/admin/brand/get_brand_by_category_id";
    private final ProductBrands brands;
    private final ProductAccess merchant;
    private final ProductPlatformAccess platform;

    ProductBrandCategoryController(
            ProductBrands brands, ProductAccess merchant, ProductPlatformAccess platform) {
        this.brands = brands;
        this.merchant = merchant;
        this.platform = platform;
    }

    @GetMapping(PATH)
    Object byCategory(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm))
            platform.require(auth, "product:brand:category-list", "GET", PATH);
        else merchant.require(auth, "product:brand:category-list", "GET", PATH);
        if (query.size() != 1
                || !query.containsKey("categoryId")
                || query.get("categoryId").size() != 1)
            throw ProductBrands.invalid("Single categoryId required");
        return brands.listByCategory(query.getFirst("categoryId"));
    }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}
}
