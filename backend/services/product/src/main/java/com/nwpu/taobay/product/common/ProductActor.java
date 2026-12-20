package com.nwpu.taobay.product.common;

/** Live merchant identity returned by the permission service, never supplied by a request body. */
public record ProductActor(String staffId, String shopId, String credentialVersion) {
    public ProductActor {
        id(staffId);
        id(shopId);
        id(credentialVersion);
    }

    public static String id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}") || Long.parseLong(value) < 1)
            throw new IllegalArgumentException("Invalid ID");
        return value;
    }
}
