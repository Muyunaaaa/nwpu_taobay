package com.nwpu.taobay.product.common;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A routing hint only: each selected realm still validates the real session and permissions. */
public final class ProductRealm {
    private ProductRealm() {}

    public static boolean platform(String value) {
        if (value == null || "MERCHANT".equals(value)) return false;
        if ("PLATFORM".equals(value)) return true;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid actor type");
    }
}
