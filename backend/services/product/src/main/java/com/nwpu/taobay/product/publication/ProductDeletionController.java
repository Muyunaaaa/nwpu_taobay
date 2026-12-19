package com.nwpu.taobay.product.publication;

import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductPlatformAccess;
import com.nwpu.taobay.product.common.ProductRealm;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("product-db")
class ProductDeletionController {
    private static final String PATH = "/mall4cloud_product/admin/spu";
    private final ProductDeletion deletion;
    private final ProductAccess access;
    private final ProductPlatformAccess platformAccess;

    ProductDeletionController(
            ProductDeletion deletion, ProductAccess access, ProductPlatformAccess platformAccess) {
        this.deletion = deletion;
        this.access = access;
        this.platformAccess = platformAccess;
    }

    @ModelAttribute
    void noCache(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @DeleteMapping(PATH)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "X-Actor-Type", required = false) String realm,
            @RequestBody(required = false) String raw,
            @RequestParam MultiValueMap<String, String> query) {
        if (ProductRealm.platform(realm)) {
            var actor = platformAccess.require(auth, "product:spu:delete", "DELETE", PATH);
            deletion.deletePlatform(actor, input(query, raw));
        } else {
            var actor = access.require(auth, "product:spu:delete", "DELETE", PATH);
            deletion.delete(actor, input(query, raw));
        }
    }

    private static String input(MultiValueMap<String, String> query, String raw) {
        if (raw != null) throw ProductDeletion.invalid("Request body is not supported");
        if (query.size() != 1 || !query.containsKey("spuId") || query.get("spuId").size() != 1)
            throw ProductDeletion.invalid("Exactly one spuId query parameter required");
        String spuId = query.getFirst("spuId");
        ProductDeletion.id(spuId);
        return spuId;
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}
}
