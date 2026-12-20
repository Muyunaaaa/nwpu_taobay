package com.nwpu.taobay.user.area;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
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
    void failureReturns503WithoutExposingDatabaseDetails() throws Exception {
        var directory = mock(AreaDirectory.class);
        when(directory.current()).thenThrow(new DataAccessResourceFailureException("private-database"));
        var http = MockMvcBuilders.standaloneSetup(new AreaController(directory)).build();
        http.perform(get("/mall4cloud_user/area/list")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("private-database"))));
    }
}
