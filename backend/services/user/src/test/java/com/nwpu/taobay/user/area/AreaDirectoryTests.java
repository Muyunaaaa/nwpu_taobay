package com.nwpu.taobay.user.area;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.StatementCallback;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional
class AreaDirectoryTests {
    @Autowired JdbcTemplate jdbc;

    @Test
    void expiryReplacesBothIndexesAndHidesDescendantsOfUnavailableAreas() {
        var clock = new AtomicLong();
        var directory = new AreaDirectory(jdbc, Duration.ofSeconds(1), clock::get);
        var first = directory.current();
        jdbc.update("UPDATE area SET status = 'UNSUPPORTED' WHERE area_code = '610000'");
        assertThat(directory.current()).isSameAs(first);
        clock.addAndGet(Duration.ofSeconds(1).toNanos());
        var refreshed = directory.current();
        assertThat(refreshed.unsupported()).contains("610000");
        assertThat(refreshed.children()).doesNotContainKeys("610000", "610100");
        assertThat(refreshed.areas()).filteredOn(a -> a.id().startsWith("61")).hasSize(1);
        jdbc.update("UPDATE area SET status = 'DISABLED' WHERE area_code = '610000'");
        clock.addAndGet(Duration.ofSeconds(1).toNanos());
        assertThat(directory.current().areas()).noneMatch(a -> a.id().startsWith("61"));
        assertThat(directory.current().children().get("0")).noneMatch(a -> a.id().equals("610000"));
    }

    @Test
    void parentRelationshipUsesInternalKeysInsteadOfCodePrefixes() {
        jdbc.update("""
                INSERT INTO area (id, parent_id, area_code, name, area_level)
                VALUES (999, 610100, '999999', '测试区', 3)
                """);
        var directory = new AreaDirectory(jdbc, Duration.ZERO);
        assertThat(directory.current().children().get("610100")).extracting(AreaDirectory.Area::id)
                .contains("999999");
        jdbc.update("UPDATE area SET status = 'DISABLED' WHERE id = 610100");
        assertThat(directory.current().areas()).noneMatch(a -> a.id().equals("999999"));
    }

    @Test
    void rejectsMissingParentsSkippedLevelsDuplicateCodesAndInvalidStatus() {
        for (String values : new String[]{"(1, 999999, '999999', '测试区', 3, 'ACTIVE')",
                "(1, 610000, '999999', '测试区', 3, 'ACTIVE')",
                "(1, NULL, '999999', '测试区', 2, 'ACTIVE')",
                "(1, NULL, '610000', '测试省', 1, 'ACTIVE')",
                "(1, NULL, '999999', '测试省', 1, 'INVALID')"}) {
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO area (id, parent_id, area_code, name, area_level, status) VALUES " + values))
                    .isInstanceOf(DataAccessException.class);
        }
    }

    @Test
    void rejectsBlankAreaNamesOnInsertAndUpdate() {
        for (String name : List.of("\t", "\n", "\u3000", "\u00a0", "\u200b", " \t\r\n\u3000")) {
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO area (id, parent_id, area_code, name, area_level)
                    VALUES (999, 610100, '999999', ?, 3)
                    """, name)).isInstanceOf(DataAccessException.class).hasMessageContaining("ck_area_visible_name");
            assertThatThrownBy(() -> jdbc.update("UPDATE area SET name = ? WHERE id = 610100", name))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_area_visible_name");
        }
    }

    @Test
    void requiresARealNameBeforeRestoringAQuarantinedArea() {
        jdbc.update("UPDATE area SET name = '待核实-610100', status = 'DISABLED' WHERE id = 610100");
        for (String status : List.of("ACTIVE", "UNSUPPORTED")) {
            assertThatThrownBy(() -> jdbc.update("UPDATE area SET status = ? WHERE id = 610100", status))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_area_visible_name");
        }
        assertThat(jdbc.update("UPDATE area SET name = '西安市', status = 'ACTIVE' WHERE id = 610100")).isOne();
    }

    @Test
    void rejectsPaddedStatusesIncludingUpdatesToExistingParents() {
        for (String status : List.of("ACTIVE ", "UNSUPPORTED  ", "DISABLED ")) {
            assertThatThrownBy(() -> jdbc.update("UPDATE area SET status = ? WHERE area_code = '610000'", status))
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("ck_area_status_no_padding");
        }
    }

    @Test
    void blockedMysqlRefreshTimesOutAndRetriesAfterBackoff() throws Exception {
        var clock = new AtomicLong();
        var directory = new AreaDirectory(jdbc, Duration.ofMinutes(1), clock::get);
        var executor = Executors.newSingleThreadExecutor();
        try (var lock = jdbc.getDataSource().getConnection(); var statement = lock.createStatement()) {
            statement.execute("LOCK TABLES area WRITE");
            try {
                var blocked = executor.submit(directory::current);
                assertThatThrownBy(() -> blocked.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(DataAccessException.class);
            } finally {
                statement.execute("UNLOCK TABLES");
            }
        } finally {
            executor.shutdownNow();
        }
        assertThatThrownBy(directory::current).isInstanceOf(DataAccessException.class);
        clock.addAndGet(TimeUnit.SECONDS.toNanos(5));
        assertThat(directory.current().children().get("0")).hasSize(34);
    }

    @Test
    void concurrentRequestsShareOneFailedRefreshAndRecoverAfterBackoff() throws Exception {
        var database = mock(JdbcTemplate.class);
        var clock = new AtomicLong();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var failure = new DataAccessResourceFailureException("offline");
        var area = new AreaDirectory.Area("610000", "0", "陕西省", true, null);
        when(database.execute(ArgumentMatchers.<StatementCallback<List<AreaDirectory.Area>>>any()))
                .thenReturn(List.of(area))
                .thenAnswer(invocation -> {
                    started.countDown();
                    if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("Refresh never released");
                    throw failure;
                })
                .thenReturn(List.of());
        var directory = new AreaDirectory(database, Duration.ofSeconds(1), clock::get);
        assertThat(directory.current().areas()).containsExactly(area);
        clock.set(TimeUnit.SECONDS.toNanos(1));
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = executor.submit(directory::current);
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(directory::current).isInstanceOf(DataAccessResourceFailureException.class)
                    .hasCauseInstanceOf(java.util.concurrent.TimeoutException.class);
            clock.addAndGet(TimeUnit.SECONDS.toNanos(30));
            release.countDown();
            assertThatThrownBy(() -> pending.get(5, TimeUnit.SECONDS)).hasCause(failure);
            clock.addAndGet(TimeUnit.SECONDS.toNanos(5) - 1);
            assertThatThrownBy(directory::current).isSameAs(failure);
            verify(database, times(2)).execute(ArgumentMatchers.<StatementCallback<List<AreaDirectory.Area>>>any());
            clock.incrementAndGet();
            assertThat(directory.current().areas()).isEmpty();
            verify(database, times(3)).execute(ArgumentMatchers.<StatementCallback<List<AreaDirectory.Area>>>any());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void failureReturns503WithoutExposingDatabaseDetails() throws Exception {
        var directory = mock(AreaDirectory.class);
        when(directory.current()).thenThrow(new DataAccessResourceFailureException("private-database"));
        var http = MockMvcBuilders.standaloneSetup(new AreaController(directory)).build();
        http.perform(get("/mall4cloud_user/area/list")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("private-database"))));
    }
}
