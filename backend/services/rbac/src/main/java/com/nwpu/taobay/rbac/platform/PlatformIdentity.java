package com.nwpu.taobay.rbac.platform;

/** Platform identities deliberately have no shop or merchant role. */
public record PlatformIdentity(String staffId, String credentialVersion) {
    public PlatformIdentity {
        id(staffId);
        id(credentialVersion);
    }

    public static String id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}"))
            throw new IllegalArgumentException("Invalid ID");
        Long.parseLong(value);
        return value;
    }
}
