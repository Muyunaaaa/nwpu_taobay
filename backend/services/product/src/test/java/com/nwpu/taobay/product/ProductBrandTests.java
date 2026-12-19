package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.brand.ProductBrands;
import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.common.ProductPlatformAccess;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@ActiveProfiles("product-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_brand_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductBrandTests {
    private static final String BASE = "/mall4cloud_product/platform/brand";
    private static final ProductPlatformActor ACTOR = new ProductPlatformActor("9001", "1");
    @Autowired ProductBrands brands;
    @MockitoSpyBean JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @MockitoBean ProductPlatformAccess access;
    @MockitoBean ProductIds ids;

    @BeforeEach
    void setup() {
        reset(access, ids);
        db.update("DELETE FROM product_brand_status_request");
        db.update("DELETE FROM product_brand_category");
        db.update("DELETE FROM product_brand");
        db.update("DELETE FROM product_catalog_audit WHERE action LIKE 'BRAND_%'");
        db.update("DELETE FROM product_category WHERE category_id IN(701,702,703)");
        db.update(
                "INSERT INTO product_category(category_id,shop_id,name,image,level,path)"
                        + " VALUES(701,0,'Platform A','/a',0,'[\"701\"]'),(702,0,'Platform"
                        + " B','/b',0,'[\"702\"]'),(703,77,'Merchant','/c',0,'[\"703\"]')");
        AtomicLong next = new AtomicLong(9007199254740993L);
        doAnswer(c -> Long.toString(next.getAndIncrement())).when(ids).next("brand");
        doReturn(ACTOR)
                .when(access)
                .require(eq("Bearer platform"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(access)
                .require(isNull(), anyString(), anyString(), anyString());
        for (String token : List.of("merchant", "member"))
            doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                    .when(access)
                    .require(eq("Bearer " + token), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(access)
                .require(eq("Bearer forbidden"), anyString(), anyString(), anyString());
    }

    @AfterEach
    void cleanupFixtures() {
        db.update("DELETE FROM product_brand_status_request");
        db.update("DELETE FROM product_brand_category");
        db.update("DELETE FROM product_brand");
        db.update("DELETE FROM product_category WHERE category_id IN(701,702,703)");
    }

    private ProductBrands.Input input(String name, String... categories) {
        return new ProductBrands.Input(name, "", "/logo", "A", 0, List.of(categories));
    }

    private ResponseEntity<JsonNode> request(
            HttpMethod method, String path, Object body, String token) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        if (path.contains("/update_brand_status"))
            headers.set("Idempotency-Key", "http-status-default");
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private Map<String, Object> body() {
        return Map.of("name", "Brand", "logo", "/logo", "firstLetter", "A");
    }

    @Test
    void persistenceAllowsDuplicateLongNamesAndOptionalCategoriesAndUnicodeDescription() {
        String name = "😀".repeat(300), logo = "/" + "x".repeat(3000);
        String id =
                brands.create(
                        ACTOR,
                        new ProductBrands.Input(
                                name, "😀".repeat(30), logo, "Z", 0, List.of("702", "701", "701")));
        var saved = brands.get(id);
        assertThat(id).isEqualTo("9007199254740993");
        assertThat(saved.name()).isEqualTo(name);
        assertThat(saved.logo()).isEqualTo(logo);
        assertThat(saved.description()).isEqualTo("😀".repeat(30));
        assertThat(saved.categoryIds()).containsExactly("701", "702");
        assertThat(saved.status()).isEqualTo(1);
        assertThat(saved.createdAt()).isNotNull();
        brands.create(ACTOR, input(name));
        assertThat(brands.page(1, 10).total()).isEqualTo(2);
        brands.update(ACTOR, id, input("Edited", "702"));
        assertThat(brands.get(id).categoryIds()).containsExactly("702");
        assertThat(brands.listByCategory("701")).isEmpty();
        assertThat(brands.listByCategory("702"))
                .extracting(ProductBrands.Brand::brandId)
                .containsExactly(id);
        assertThat(brands.toggle(ACTOR, id, java.util.UUID.randomUUID().toString()).status())
                .isZero();
        assertThat(brands.listByCategory("702")).isEmpty();
        assertThat(brands.toggle(ACTOR, id, java.util.UUID.randomUUID().toString()).status())
                .isEqualTo(1);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_catalog_audit WHERE staff_id=9001 AND"
                                        + " shop_id=0 AND action LIKE 'BRAND_%'",
                                Integer.class))
                .isEqualTo(5);
    }

    @Test
    void rejectsMerchantCategoryBadFieldsAndMissingTargetsWithoutWrites() {
        for (String category : List.of("703", "999"))
            assertThatThrownBy(() -> brands.create(ACTOR, input("Brand", category)))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
        for (ProductBrands.Input invalid :
                List.of(
                        new ProductBrands.Input(" ", "", "/logo", "A", 0, List.of()),
                        new ProductBrands.Input("B", "😀".repeat(31), "/logo", "A", 0, List.of()),
                        new ProductBrands.Input("B", "", " ", "A", 0, List.of()),
                        new ProductBrands.Input("B", "", "/logo", "a", 0, List.of()),
                        new ProductBrands.Input("B", "", "/logo", "A", -1, List.of())))
            assertThatThrownBy(() -> brands.create(ACTOR, invalid))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> brands.get("01"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> brands.delete(ACTOR, "999"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
        assertThat(brands.page(1, 10).total()).isZero();
    }

    @Test
    void categoryForeignKeyPreventsDanglingLinksAndBrandDeleteRemovesOnlyOwnLinks() {
        String a = brands.create(ACTOR, input("A", "701")),
                b = brands.create(ACTOR, input("B", "701"));
        assertThatThrownBy(() -> db.update("DELETE FROM product_category WHERE category_id=701"))
                .isInstanceOf(DataAccessException.class);
        brands.delete(ACTOR, a);
        assertThat(brands.get(b).categoryIds()).containsExactly("701");
        brands.delete(ACTOR, b);
        assertThat(db.update("DELETE FROM product_category WHERE category_id=701")).isEqualTo(1);
    }

    @Test
    void auditFailureRollsBackCreateUpdateToggleAndDeleteIncludingLinks() {
        String id = brands.create(ACTOR, input("Original", "701"));
        db.update("DELETE FROM product_catalog_audit WHERE action LIKE 'BRAND_%'");
        for (String action :
                List.of("BRAND_CREATE", "BRAND_UPDATE", "BRAND_STATUS", "BRAND_DELETE")) {
            db.execute(
                    "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_brand_audit"
                            + " CHECK(action <> '"
                            + action
                            + "')");
            try {
                assertThatThrownBy(
                                () -> {
                                    switch (action) {
                                        case "BRAND_CREATE" ->
                                                brands.create(ACTOR, input("New", "702"));
                                        case "BRAND_UPDATE" ->
                                                brands.update(ACTOR, id, input("Changed", "702"));
                                        case "BRAND_STATUS" ->
                                                brands.toggle(
                                                        ACTOR,
                                                        id,
                                                        java.util.UUID.randomUUID().toString());
                                        default -> brands.delete(ACTOR, id);
                                    }
                                })
                        .isInstanceOf(DataAccessException.class);
                assertThat(brands.page(1, 10).total()).isEqualTo(1);
                assertThat(brands.get(id).name()).isEqualTo("Original");
                assertThat(brands.get(id).categoryIds()).containsExactly("701");
                assertThat(brands.get(id).status()).isEqualTo(1);
            } finally {
                db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_brand_audit");
            }
        }
    }

    @Test
    void concurrentTogglesSerializeInsteadOfLosingUpdates() throws Exception {
        String id = brands.create(ACTOR, input("Concurrent"));
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var a =
                    pool.submit(
                            () -> {
                                start.await();
                                return brands.toggle(
                                        ACTOR, id, java.util.UUID.randomUUID().toString());
                            });
            var b =
                    pool.submit(
                            () -> {
                                start.await();
                                return brands.toggle(
                                        ACTOR, id, java.util.UUID.randomUUID().toString());
                            });
            start.countDown();
            a.get(10, TimeUnit.SECONDS);
            b.get(10, TimeUnit.SECONDS);
            assertThat(brands.get(id).status()).isEqualTo(1);
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM product_catalog_audit WHERE"
                                            + " action='BRAND_STATUS'",
                                    Integer.class))
                    .isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void httpContractEnforcesPrecisePermissionsAndStrictRequestFields() {
        for (String token : List.of("member", "merchant"))
            assertThat(request(HttpMethod.POST, BASE, body(), token).getStatusCode().value())
                    .isEqualTo(401);
        assertThat(request(HttpMethod.POST, BASE, body(), null).getStatusCode().value())
                .isEqualTo(401);
        assertThat(request(HttpMethod.POST, BASE, body(), "forbidden").getStatusCode().value())
                .isEqualTo(403);
        var created = request(HttpMethod.POST, BASE, body(), "platform");
        assertThat(created.getStatusCode().value()).isEqualTo(200);
        String id = created.getBody().path("brandId").textValue();
        assertThat(id).isEqualTo("9007199254740993");
        verify(access).require("Bearer platform", "product:brand:create", "POST", BASE);
        assertThat(
                        request(HttpMethod.GET, BASE + "?brandId=" + id, null, "platform")
                                .getBody()
                                .path("status")
                                .intValue())
                .isEqualTo(1);
        verify(access).require("Bearer platform", "product:brand:read", "GET", BASE);
        var page = request(HttpMethod.GET, BASE + "/page", null, "platform").getBody();
        assertThat(page.path("page").intValue()).isEqualTo(1);
        assertThat(page.path("size").intValue()).isEqualTo(10);
        verify(access).require("Bearer platform", "product:brand:page", "GET", BASE + "/page");
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        BASE + "/update_brand_status",
                                        Map.of("brandId", id),
                                        "platform")
                                .getBody()
                                .path("status")
                                .intValue())
                .isZero();
        verify(access)
                .require(
                        "Bearer platform",
                        "product:brand:status",
                        "PUT",
                        BASE + "/update_brand_status");
        var edit = new java.util.HashMap<String, Object>(body());
        edit.put("brandId", id);
        assertThat(request(HttpMethod.PUT, BASE, edit, "platform").getStatusCode().value())
                .isEqualTo(200);
        verify(access).require("Bearer platform", "product:brand:update", "PUT", BASE);
        assertThat(
                        request(HttpMethod.DELETE, BASE + "?brandId=" + id, null, "platform")
                                .getStatusCode()
                                .value())
                .isEqualTo(200);
        verify(access).require("Bearer platform", "product:brand:delete", "DELETE", BASE);
    }

    @Test
    void httpRejectsUnknownDuplicateQueriesAndCoercedOrServerOwnedJson() {
        for (String query :
                List.of(
                        "page=1&page=2",
                        "size=101",
                        "page=0",
                        "page=01",
                        "size=1.2",
                        "page=999999999999999999999",
                        "name=x"))
            assertThat(
                            request(HttpMethod.GET, BASE + "/page?" + query, null, "platform")
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        for (String query : List.of("brandId=1&brandId=2", "shopId=0", "brandId=01"))
            assertThat(
                            request(HttpMethod.GET, BASE + "?" + query, null, "platform")
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        for (Map<String, Object> extra :
                List.of(
                        Map.<String, Object>of("brandId", "1"),
                        Map.<String, Object>of("status", 1),
                        Map.<String, Object>of("shopId", "0"),
                        Map.<String, Object>of("sortOrder", "1"),
                        Map.<String, Object>of("sortOrder", 1.5),
                        Map.<String, Object>of("categoryIds", List.of(701)),
                        Map.<String, Object>of("name", 123))) {
            var payload = new java.util.HashMap<String, Object>(body());
            payload.putAll(extra);
            assertThat(request(HttpMethod.POST, BASE, payload, "platform").getStatusCode().value())
                    .isEqualTo(400);
        }
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        BASE + "/update_brand_status",
                                        Map.of("brandId", "1", "status", 0),
                                        "platform")
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(
                        request(HttpMethod.POST, BASE + "?x=y", body(), "platform")
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(brands.page(1, 10).total()).isZero();
    }

    @Test
    void leafOutageFailsBeforeAnyWriteAndSqlFailureReturns503() {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(ids)
                .next("brand");
        assertThat(request(HttpMethod.POST, BASE, body(), "platform").getStatusCode().value())
                .isEqualTo(503);
        assertThat(brands.page(1, 10).total()).isZero();
        doReturn("9007199254740993").when(ids).next("brand");
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_brand_audit CHECK(action"
                        + " <> 'BRAND_CREATE')");
        try {
            assertThat(request(HttpMethod.POST, BASE, body(), "platform").getStatusCode().value())
                    .isEqualTo(503);
            assertThat(brands.page(1, 10).total()).isZero();
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_brand_audit");
        }
    }

    @Test
    void durableToggleReplayReturnsOriginalSnapshotAfterOtherChangesAndDeletion() {
        String id = brands.create(ACTOR, input("Original", "701"));
        var first = brands.toggle(ACTOR, id, "first");
        assertThat(first.status()).isZero();
        assertThat(brands.toggle(ACTOR, id, "first")).isEqualTo(first);
        assertThat(brands.toggle(ACTOR, id, "second").status()).isEqualTo(1);
        brands.update(ACTOR, id, input("Changed", "702"));
        assertThat(brands.toggle(ACTOR, id, "first")).isEqualTo(first);
        assertThat(brands.get(id).status()).isEqualTo(1);
        String other = brands.create(ACTOR, input("Other"));
        assertThatThrownBy(() -> brands.toggle(ACTOR, other, "first"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(brands.toggle(new ProductPlatformActor("9002", "1"), other, "first").status())
                .isZero();
        brands.delete(ACTOR, id);
        assertThat(brands.toggle(ACTOR, id, "first")).isEqualTo(first);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_catalog_audit WHERE staff_id=9001 AND"
                                        + " action='BRAND_STATUS'",
                                Integer.class))
                .isEqualTo(2);
    }

    @Test
    void failedAuditRollsBackKeyAndAllowsSuccessfulRetry() {
        String id = brands.create(ACTOR, input("Retry"));
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_brand_status_audit"
                        + " CHECK(action <> 'BRAND_STATUS')");
        try {
            assertThatThrownBy(() -> brands.toggle(ACTOR, id, "retry-key"))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_brand_status_audit");
        }
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_brand_status_request", Integer.class))
                .isZero();
        assertThat(brands.get(id).status()).isEqualTo(1);
        assertThat(brands.toggle(ACTOR, id, "retry-key").status()).isZero();
        assertThat(brands.toggle(ACTOR, id, "retry-key").status()).isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_catalog_audit WHERE"
                                        + " action='BRAND_STATUS'",
                                Integer.class))
                .isEqualTo(1);
    }

    @Test
    void concurrentSameKeyTogglesExactlyOnce() throws Exception {
        String id = brands.create(ACTOR, input("Concurrent retry"));
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var a =
                    pool.submit(
                            () -> {
                                start.await();
                                return brands.toggle(ACTOR, id, "same-key");
                            });
            var b =
                    pool.submit(
                            () -> {
                                start.await();
                                return brands.toggle(ACTOR, id, "same-key");
                            });
            start.countDown();
            assertThat(a.get(10, TimeUnit.SECONDS)).isEqualTo(b.get(10, TimeUnit.SECONDS));
            assertThat(brands.get(id).status()).isZero();
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM product_catalog_audit WHERE"
                                            + " action='BRAND_STATUS'",
                                    Integer.class))
                    .isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void statusHttpRequiresOneCanonicalAsciiIdempotencyHeaderAndRetriesSameResponse() {
        String id = brands.create(ACTOR, input("HTTP retry"));
        for (String key : java.util.Arrays.asList(null, "", "bad key", "é", "x".repeat(129))) {
            var headers = new HttpHeaders();
            headers.setBearerAuth("platform");
            if (key != null) headers.set("Idempotency-Key", key);
            var response =
                    http.exchange(
                            BASE + "/update_brand_status",
                            HttpMethod.PUT,
                            new HttpEntity<>(Map.of("brandId", id), headers),
                            JsonNode.class);
            assertThat(response.getStatusCode().value()).isEqualTo(400);
        }
        var first =
                request(
                        HttpMethod.PUT,
                        BASE + "/update_brand_status",
                        Map.of("brandId", id),
                        "platform");
        var second =
                request(
                        HttpMethod.PUT,
                        BASE + "/update_brand_status",
                        Map.of("brandId", id),
                        "platform");
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(brands.get(id).status()).isZero();
    }

    @Test
    void categoryLinksLoadInBatchesOf500WithoutQueriesInsideRowMapper() {
        for (int n = 1; n <= 1001; n++) {
            db.update(
                    "INSERT INTO product_brand(brand_id,name,description,logo,first_letter)"
                            + " VALUES(?,'Batch','','/logo','B')",
                    n);
            db.update("INSERT INTO product_brand_category(brand_id,category_id) VALUES(?,701)", n);
        }
        clearInvocations(db);
        var listed = brands.listByCategory("701");
        assertThat(listed).hasSize(1001);
        assertThat(listed).allSatisfy(b -> assertThat(b.categoryIds()).containsExactly("701"));
        assertThat(linkQueries()).isEqualTo(3);
        clearInvocations(db);
        assertThat(brands.page(1, 100).records()).hasSize(100);
        assertThat(linkQueries()).isEqualTo(1);
    }

    private long linkQueries() {
        // JdbcTemplate's String overloads delegate through several other String overloads.
        // Count only the final prepared-query boundary, once per actual JDBC execution.
        return mockingDetails(db).getInvocations().stream()
                .filter(
                        i ->
                                i.getMethod().getName().equals("query")
                                        && i.getMethod().getParameterCount() == 3
                                        && i.getMethod().getParameterTypes()[0]
                                                == org.springframework.jdbc.core
                                                        .PreparedStatementCreator.class
                                        && i.getArguments()[0]
                                                instanceof
                                                org.springframework.jdbc.core.SqlProvider sql
                                        && sql.getSql().contains("FROM product_brand_category"))
                .count();
    }
}
