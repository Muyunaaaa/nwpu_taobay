package com.nwpu.taobay.rbac.permission;

public record MerchantIdentity(String staffId, String shopId, String credentialVersion) {
    static String id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}"))
            throw new IllegalArgumentException("Invalid ID");
        Long.parseLong(value);
        return value;
    }

    public MerchantIdentity {
        id(staffId);
        id(shopId);
        id(credentialVersion);
    }
}
