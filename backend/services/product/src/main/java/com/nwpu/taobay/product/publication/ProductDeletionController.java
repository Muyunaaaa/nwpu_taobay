package com.nwpu.taobay.product.publication;

import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductPlatformAccess;
import com.nwpu.taobay.product.common.ProductRealm;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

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
            HttpServletRequest request) {
        if (ProductRealm.platform(realm)) {
            var actor = platformAccess.require(auth, "product:spu:delete", "DELETE", PATH);
            deletion.deletePlatform(actor, input(request));
        } else {
            var actor = access.require(auth, "product:spu:delete", "DELETE", PATH);
            deletion.delete(actor, input(request));
        }
    }

    private static String input(HttpServletRequest request) {
        try {
            // FormContentFilter may already have consumed a form body. Its framing still
            // distinguishes that body from query parameters, including chunked requests.
            if (request.getContentLengthLong() > 0
                    || request.getHeader("Transfer-Encoding") != null
                    || request.getInputStream().read() != -1)
                throw ProductDeletion.invalid("Request body is not supported");
        } catch (IOException failure) {
            throw ProductDeletion.invalid("Request body cannot be read");
        }
        var query = request.getParameterMap();
        if (request.getQueryString() == null
                || query.size() != 1
                || !query.containsKey("spuId")
                || query.get("spuId").length != 1)
            throw ProductDeletion.invalid("Exactly one spuId query parameter required");
        String spuId = query.get("spuId")[0];
        ProductDeletion.id(spuId);
        return spuId;
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}
}
