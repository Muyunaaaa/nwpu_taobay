package com.nwpu.taobay.product.common;

/** Live platform identity; never represented as a merchant with shopId zero. */
public record ProductPlatformActor(String staffId, String credentialVersion) {
    public ProductPlatformActor {
        ProductActor.id(staffId);
        ProductActor.id(credentialVersion);
    }
}
