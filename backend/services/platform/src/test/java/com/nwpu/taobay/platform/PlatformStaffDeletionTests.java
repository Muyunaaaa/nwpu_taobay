package com.nwpu.taobay.platform;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.platform.account.PlatformAccounts;
import com.nwpu.taobay.platform.cleanup.PlatformStaffCleanupClient;
import com.nwpu.taobay.platform.cleanup.PlatformStaffDeletionDelivery;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Map;

@ActiveProfiles("platform-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "login.service-token=platform-cleanup-test-secret-at-least-32",
            "platform.staff-cleanup-scheduling-enabled=false",
            "spring.datasource.url=jdbc:tc:mysql:8.4:///platform_deletion_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class PlatformStaffDeletionTests {
    @Autowired PlatformAccounts accounts;
    @Autowired PlatformStaffDeletionDelivery delivery;
    @Autowired JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @MockitoBean PlatformStaffCleanupClient cleanup;

    @AfterEach
    void clear() {
        db.update("DELETE FROM platform_staff");
        db.update("DELETE FROM platform_staff_audit");
        db.update("DELETE FROM platform_staff_cleanup_outbox");
    }

    private void staff() {
        accounts.createStaff(1, 9007199254740993L, "平台员工", "/avatar", null, null);
        accounts.createAccount(1, 9007199254740993L, "operator_1", "123456", 1);
    }

    @Test
    void deletionQueuesActualOperatorAndRetriesAfterLostResponseAcrossWorkerInstances() {
        staff();
        accounts.deleteStaff(7, 9007199254740993L);
        assertThat(accounts.staffExists(9007199254740993L)).isFalse();
        assertThat(accounts.activeIdentity(9007199254740993L, 1)).isEmpty();
        assertThat(
                        db.queryForObject(
                                "SELECT operator_id FROM platform_staff_cleanup_outbox",
                                Long.class))
                .isEqualTo(7L);
        when(cleanup.clean("9007199254740993", "7")).thenReturn(false, true);
        delivery.deliverPending();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_staff_cleanup_outbox",
                                Integer.class))
                .isEqualTo(1);
        // A fresh worker sees the durable event after a restart or a lost acknowledgement.
        new PlatformStaffDeletionDelivery(db, cleanup).deliverPending();
        delivery.deliverPending();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM platform_staff_cleanup_outbox",
                                Integer.class))
                .isZero();
        verify(cleanup, times(2)).clean("9007199254740993", "7");
    }

    @Test
    void auditFailureRollsBackStaffAccountAndCleanupEventTogether() {
        staff();
        db.execute("ALTER TABLE platform_staff_audit RENAME TO platform_staff_audit_offline");
        try {
            assertThatThrownBy(() -> accounts.deleteStaff(7, 9007199254740993L))
                    .isInstanceOf(DataAccessException.class);
            assertThat(accounts.staffExists(9007199254740993L)).isTrue();
            assertThat(accounts.verifyPassword("operator_1", "123456")).isPresent();
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM platform_staff_cleanup_outbox",
                                    Integer.class))
                    .isZero();
            delivery.deliverPending();
            verifyNoInteractions(cleanup);
        } finally {
            db.execute("ALTER TABLE platform_staff_audit_offline RENAME TO platform_staff_audit");
        }
    }

    @Test
    void outboxFailurePreventsDeletionAndDoesNotLeaveSuccessfulAudit() {
        staff();
        db.execute(
                "ALTER TABLE platform_staff_cleanup_outbox RENAME TO"
                    + " platform_staff_cleanup_outbox_offline");
        try {
            assertThatThrownBy(() -> accounts.deleteStaff(7, 9007199254740993L))
                    .isInstanceOf(DataAccessException.class);
            assertThat(accounts.staffExists(9007199254740993L)).isTrue();
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM platform_staff_audit WHERE"
                                        + " action='DELETE_STAFF'",
                                    Integer.class))
                    .isZero();
        } finally {
            db.execute(
                    "ALTER TABLE platform_staff_cleanup_outbox_offline RENAME TO"
                        + " platform_staff_cleanup_outbox");
        }
    }

    @Test
    void existenceEndpointRequiresSecretAndDisabledProfilesStillExist() {
        staff();
        accounts.updateAccount(1, 9007199254740993L, "operator_1", null, 0);
        String path = "/internal/platform-staff/exists";
        var body = Map.of("staffId", "9007199254740993");
        assertThat(http.postForEntity(path, body, String.class).getStatusCode().value())
                .isEqualTo(403);
        var h = new HttpHeaders();
        h.set("X-Login-Service-Token", "platform-cleanup-test-secret-at-least-32");
        var result = http.postForEntity(path, new HttpEntity<>(body, h), JsonNode.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        assertThat(result.getBody().path("exists").booleanValue()).isTrue();
        assertThat(
                        http.postForEntity(
                                        path,
                                        new HttpEntity<>(Map.of("staffId", 1), h),
                                        String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        accounts.deleteStaff(7, 9007199254740993L);
        assertThat(
                        http.postForEntity(path, new HttpEntity<>(body, h), JsonNode.class)
                                .getBody()
                                .path("exists")
                                .booleanValue())
                .isFalse();
    }
}
