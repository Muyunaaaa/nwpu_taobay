package com.nwpu.taobay.rbac.platform;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("rbac-db")
public class PlatformPermissionLock {
    private final JdbcTemplate db;

    public PlatformPermissionLock(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire() {
        db.update(
                "INSERT INTO platform_permission_lock(lock_id) VALUES(1) ON DUPLICATE KEY UPDATE"
                        + " lock_id=lock_id");
    }
}
