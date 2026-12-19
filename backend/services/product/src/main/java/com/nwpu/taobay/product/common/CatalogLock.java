package com.nwpu.taobay.product.common;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("product-db")
public class CatalogLock {
    private final JdbcTemplate db;

    public CatalogLock(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire(String shopId) {
        if (!"0".equals(shopId)) ProductActor.id(shopId);
        db.update(
                "INSERT INTO product_catalog_lock(shop_id) VALUES (?) ON DUPLICATE KEY UPDATE"
                    + " shop_id=shop_id",
                shopId);
    }
}
