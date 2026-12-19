package com.nwpu.taobay.platform.cleanup;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** At-least-once delivery. Duplicate workers, lost responses and restarts preserve retry safety. */
@Service
@Profile("platform-db")
public class PlatformStaffDeletionDelivery {
    private final JdbcTemplate db;
    private final PlatformStaffCleanupClient client;

    public PlatformStaffDeletionDelivery(JdbcTemplate db, PlatformStaffCleanupClient client) {
        this.db = db;
        this.client = client;
    }

    @Scheduled(
            fixedDelayString = "${platform.staff-cleanup-delay-ms:10000}",
            initialDelayString = "${platform.staff-cleanup-delay-ms:10000}")
    public void deliverPending() {
        var pending =
                db.query(
                        "SELECT staff_id, operator_id FROM platform_staff_cleanup_outbox ORDER BY"
                            + " created_at, staff_id LIMIT 50",
                        (row, index) ->
                                new Deletion(
                                        row.getString("staff_id"), row.getString("operator_id")));
        for (var deletion : pending) {
            if (client.clean(deletion.staffId(), deletion.operatorId())) {
                db.update(
                        "DELETE FROM platform_staff_cleanup_outbox WHERE staff_id = ? AND"
                            + " operator_id = ?",
                        deletion.staffId(),
                        deletion.operatorId());
            }
        }
    }

    private record Deletion(String staffId, String operatorId) {}
}
