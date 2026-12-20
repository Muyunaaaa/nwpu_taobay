package com.nwpu.taobay.rbac.permission;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One exclusive InnoDB row lock for every authorization mutation in a shop. */
@Component
@Profile("rbac-db")
public class ShopPermissionLock {
    private final JdbcTemplate db;

    public ShopPermissionLock(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire(String shopId) {
        MerchantIdentity.id(shopId);
        // The duplicate-key UPDATE obtains an exclusive lock directly. INSERT IGNORE followed
        // by SELECT FOR UPDATE can deadlock when concurrent shared duplicate-key locks upgrade.
        db.update(
                "INSERT INTO merchant_permission_lock(shop_id) VALUES (?)"
                        + " ON DUPLICATE KEY UPDATE shop_id=shop_id",
                shopId);
    }
}
