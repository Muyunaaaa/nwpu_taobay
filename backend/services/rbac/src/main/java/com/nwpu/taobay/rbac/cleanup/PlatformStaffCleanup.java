package com.nwpu.taobay.rbac.cleanup;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.rbac.platform.PlatformIdentity;
import com.nwpu.taobay.rbac.platform.PlatformPermissionLock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@Service
@Profile("rbac-db")
public class PlatformStaffCleanup {
    private final JdbcTemplate db;
    private final PlatformPermissionLock lock;
    private final PlatformStaffExistenceClient platform;
    private final String secret;

    public PlatformStaffCleanup(
            JdbcTemplate db,
            PlatformPermissionLock lock,
            PlatformStaffExistenceClient platform,
            @Value("${login.service-token:}") String secret) {
        this.db = db;
        this.lock = lock;
        this.platform = platform;
        this.secret = secret;
    }

    @Transactional
    public void clean(String staffId, String operatorId) {
        PlatformIdentity.id(staffId);
        PlatformIdentity.id(operatorId);
        JsonNode result;
        try {
            if (secret.length() < 32) throw new IllegalStateException("Missing service credential");
            result = platform.exists(secret, Map.of("staffId", staffId));
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(
                    SERVICE_UNAVAILABLE, "Platform existence unavailable");
        }
        if (result == null || !result.isObject() || !result.path("exists").isBoolean())
            throw new ResponseStatusException(
                    SERVICE_UNAVAILABLE, "Invalid platform existence response");
        if (result.path("exists").booleanValue())
            throw new ResponseStatusException(CONFLICT, "Platform staff still exists");
        lock.acquire();
        boolean first =
                db.update(
                                "INSERT IGNORE INTO platform_staff_tombstone(staff_id) VALUES(?)",
                                staffId)
                        == 1;
        db.update("DELETE FROM platform_staff_role WHERE staff_id=?", staffId);
        if (first) {
            db.update(
                    "INSERT INTO platform_permission_audit(operator_id,action,target_id,detail) "
                        + "VALUES(?,'STAFF_DELETED_CLEANUP',?,JSON_OBJECT('systemCleanup',true,'source','platform-deletion-outbox'))",
                    operatorId,
                    staffId);
        }
    }
}
