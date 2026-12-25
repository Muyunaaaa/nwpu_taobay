package com.nwpu.taobay.product.stock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@Profile("product-db")
@EnableScheduling
@ConditionalOnProperty(name = "product.stock-expiry-enabled", havingValue = "true", matchIfMissing = true)
public class StockLockExpiry {
    private static final Logger log = LoggerFactory.getLogger(StockLockExpiry.class);
    private final JdbcTemplate db;
    private final SkuStockLocks locks;

    public StockLockExpiry(JdbcTemplate db, SkuStockLocks locks) {
        this.db = db;
        this.locks = locks;
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    public void releaseExpired() {
        var due = db.queryForList("""
                SELECT order_no FROM product_sku_stock_lock
                WHERE status='LOCKED' AND expires_at<=CURRENT_TIMESTAMP(6)
                ORDER BY expires_at,order_no LIMIT 100
                """, String.class);
        for (String orderNo : due) {
            try {
                // Separate transactions let other orders proceed after a failed release.
                locks.expire(orderNo);
            } catch (RuntimeException failure) {
                log.warn("Stock expiry failed for order {}, will retry", orderNo, failure);
            }
        }
    }
}
