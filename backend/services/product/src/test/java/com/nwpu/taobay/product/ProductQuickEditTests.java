package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.publication.ProductQuickEdit;
import com.nwpu.taobay.product.publication.ProductQuickEdit.Input;
import com.nwpu.taobay.product.publication.ProductQuickEdit.SkuChange;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@ActiveProfiles("product-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_quick_edit_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductQuickEditTests {
    private static final String PATH = "/mall4cloud_product/m/spu/update_spu_data";
    private static final String SPU = "9007199254740993";
    private static final String RED = "9007199254740994";
    private static final String BLUE = "9007199254740995";
    private static final ProductActor ACTOR = new ProductActor("9001", "77", "1");
    private static final ProductActor OTHER = new ProductActor("9002", "88", "1");
    @Autowired ProductQuickEdit edit;
    @Autowired JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean ProductAccess access;
    @MockitoBean ProductIds ids;

    @BeforeEach
    void setup() {
        reset(access, ids);
        db.update("DELETE FROM product_spu_attr_reference");
        db.update("DELETE FROM product_sku");
        db.update("DELETE FROM product_spu");
        db.update("DELETE FROM product_catalog_audit");
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,shop_id,name,description,main_image,detail_images,thumbnails,published,selling_points,sort_order,total_stock,basic_attributes,sales_attributes)"
                    + " VALUES(?,77,'Before','<p>Keep"
                    + " description</p>','/main','[\"/detail\"]','[\"/thumb\"]',TRUE,'Keep selling"
                    + " points',7,12,'[{\"attrId\":\"901\",\"name\":\"Material\",\"value\":\"cotton\"}]',?)",
                SPU,
                "[{\"attrId\":\"911\",\"source\":\"MERCHANT\",\"name\":\"Color\",\"values\":[{\"value\":\"red\",\"image\":\"/red\"},{\"value\":\"blue\",\"image\":null}]}]");
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,shop_id,name,description,detail_images,thumbnails,published,basic_attributes,sales_attributes,total_stock)"
                    + " VALUES(201,88,'Other','','[]','[]',FALSE,'[]','[]',9),(301,77,'Legacy','','[]','[]',FALSE,NULL,NULL,NULL)");
        db.update(
                "INSERT INTO"
                    + " product_sku(sku_id,spu_id,specs,price,price_fen,market_price_fen,available_stock)"
                    + " VALUES(?,?,"
                    + " '{\"Color\":\"red\"}',12.34,1234,2345,5),(?,?,'{\"Color\":\"blue\"}',23.45,2345,3456,7),(202,201,'{}',9,900,1000,9),(302,301,'{}',8,NULL,NULL,8)",
                RED,
                SPU,
                BLUE,
                SPU);
        db.update(
                "INSERT INTO product_spu_attr_reference(spu_id,attr_id,attr_source)"
                        + " VALUES(?,901,'PLATFORM'),(?,911,'MERCHANT')",
                SPU,
                SPU);
        doReturn(ACTOR)
                .when(access)
                .require(eq("Bearer merchant"), anyString(), anyString(), anyString());
        doReturn(OTHER)
                .when(access)
                .require(eq("Bearer other"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(access)
                .require(isNull(), anyString(), anyString(), anyString());
        for (String token : List.of("member", "platform"))
            doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                    .when(access)
                    .require(eq("Bearer " + token), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(access)
                .require(eq("Bearer forbidden"), anyString(), anyString(), anyString());
    }

    private SkuChange sku(String id, String price, Integer stock) {
        return new SkuChange(id, price == null ? null : new BigDecimal(price), stock);
    }

    private Map<String, Object> product() {
        return db.queryForMap("SELECT * FROM product_spu WHERE spu_id=?", SPU);
    }

    private Map<String, Object> row(String id) {
        return db.queryForMap("SELECT * FROM product_sku WHERE sku_id=?", id);
    }

    private List<Map<String, Object>> snapshot() {
        return List.of(product(), row(RED), row(BLUE));
    }

    private void status(int status, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(status));
    }

    private ResponseEntity<JsonNode> request(String path, Object body, String token) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.PUT, new HttpEntity<>(body, headers), JsonNode.class);
    }

    @Test
    void updatesOnlyRequestedFieldsAndPreservesPublicationReferencesAndIdentity() {
        var beforeProduct = product();
        var beforeRed = row(RED);
        var beforeBlue = row(BLUE);
        var references =
                db.queryForList("SELECT * FROM product_spu_attr_reference ORDER BY attr_id");
        edit.update(ACTOR, SPU, new Input("Edited 😀", 32767, List.of(sku(RED, "0.01", 8))));
        assertThat(product())
                .containsEntry("name", "Edited 😀")
                .containsEntry("sort_order", 32767)
                .containsEntry("total_stock", 15L)
                .containsEntry(
                        "content_revision",
                        ((Number) beforeProduct.get("content_revision")).longValue() + 1);
        for (String key :
                List.of("name", "sort_order", "total_stock", "content_revision", "updated_at")) {
            beforeProduct.remove(key);
        }
        assertThat(product()).containsAllEntriesOf(beforeProduct);
        assertThat(row(RED))
                .containsEntry("price", new BigDecimal("0.01"))
                .containsEntry("price_fen", 1L)
                .containsEntry("available_stock", 8);
        for (String key : List.of("price", "price_fen", "available_stock")) beforeRed.remove(key);
        assertThat(row(RED)).containsAllEntriesOf(beforeRed);
        assertThat(row(BLUE)).isEqualTo(beforeBlue);
        assertThat(db.queryForList("SELECT * FROM product_spu_attr_reference ORDER BY attr_id"))
                .isEqualTo(references);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                .isEqualTo(1);
        assertThat(
                        db.queryForMap(
                                "SELECT staff_id,shop_id,action,target_id FROM"
                                        + " product_catalog_audit"))
                .containsEntry("staff_id", 9001L)
                .containsEntry("shop_id", 77L)
                .containsEntry("action", "SPU_QUICK_UPDATE")
                .containsEntry("target_id", Long.parseLong(SPU));
        verifyNoInteractions(ids);
    }

    @Test
    void independentPatchesPreserveUnpublishedStateAndAbsoluteRetriesDoNotAddStock() {
        db.update("UPDATE product_spu SET published=FALSE WHERE spu_id=?", SPU);
        edit.update(ACTOR, SPU, new Input("Name only", null, null));
        assertThat(product()).containsEntry("name", "Name only").containsEntry("sort_order", 7);
        edit.update(ACTOR, SPU, new Input(null, 0, null));
        var stock = new Input(null, null, List.of(sku(RED, null, 10), sku(BLUE, null, 7)));
        edit.update(ACTOR, SPU, stock);
        edit.update(ACTOR, SPU, stock);
        assertThat(row(RED)).containsEntry("available_stock", 10);
        assertThat(product()).containsEntry("total_stock", 17L).containsEntry("sort_order", 0);
        assertThat(
                        ((Number)
                                        db.queryForObject(
                                                "SELECT published+0 FROM product_spu WHERE"
                                                        + " spu_id=?",
                                                Integer.class,
                                                SPU))
                                .intValue())
                .isZero();
        assertThat(row(RED)).containsEntry("price_fen", 1234L);
        verifyNoInteractions(ids);
    }

    @Test
    void pricesKeepExactFenIncludingSigned64BoundaryWithoutRounding() {
        for (String price : List.of("0.01", "1.2300", "1E+2", "92233720368547758.07")) {
            edit.update(ACTOR, SPU, new Input(null, null, List.of(sku(RED, price, null))));
            long fen = new BigDecimal(price).movePointRight(2).longValueExact();
            assertThat(row(RED)).containsEntry("price_fen", fen);
            assertThat((BigDecimal) row(RED).get("price"))
                    .isEqualByComparingTo(new BigDecimal(price));
            assertThat(row(RED)).containsEntry("market_price_fen", 2345L);
        }
        assertThat(product()).containsEntry("total_stock", 12L);
        var before = snapshot();
        for (String price : List.of("0", "-0.01", "0.001", "1.999", "92233720368547758.08"))
            status(
                    400,
                    () ->
                            edit.update(
                                    ACTOR,
                                    SPU,
                                    new Input(null, null, List.of(sku(RED, price, null)))));
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void stockDecreaseInLaterSkuRollsBackAllRequestedChanges() {
        var before = snapshot();
        status(
                409,
                () ->
                        edit.update(
                                ACTOR,
                                SPU,
                                new Input(
                                        "Should roll back",
                                        3,
                                        List.of(sku(RED, "50", 6), sku(BLUE, "60", 6)))));
        assertThat(snapshot()).isEqualTo(before);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                .isZero();
    }

    @Test
    void wrongShopMissingProductsAndForeignSkusDoNotMutateAnything() {
        var before = snapshot();
        status(404, () -> edit.update(OTHER, SPU, new Input("Denied", null, null)));
        status(404, () -> edit.update(ACTOR, "999", new Input("Missing", null, null)));
        for (String sku : List.of("202", "302", "999"))
            status(
                    404,
                    () ->
                            edit.update(
                                    ACTOR,
                                    SPU,
                                    new Input(
                                            "Denied",
                                            4,
                                            List.of(sku(RED, "99", 6), sku(sku, "99", null)))));
        assertThat(snapshot()).isEqualTo(before);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                .isZero();
    }

    @Test
    void foreignSkuAlwaysReturns404BeforeStockValidationRegardlessOfOrder() {
        var before = snapshot();
        var decrease = sku(RED, "99", 1);
        var foreign = sku("202", "99", null);
        for (var skus : List.of(List.of(decrease, foreign), List.of(foreign, decrease))) {
            status(404, () -> edit.update(ACTOR, SPU, new Input("Denied", 4, skus)));
            assertThat(snapshot()).isEqualTo(before);
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                .isZero();
    }

    @Test
    void missingBodyStillRequiresLiveAuthorizationBeforeReturning400() {
        var before = snapshot();
        for (String token : new String[] {null, "member", "platform", "forbidden", "merchant"}) {
            int expected = "merchant".equals(token) ? 400 : "forbidden".equals(token) ? 403 : 401;
            var response = request(PATH, null, token);
            assertThat(response.getStatusCode().value()).as("token %s", token).isEqualTo(expected);
            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            verify(access)
                    .require(
                            token == null ? null : "Bearer " + token,
                            "product:spu:update_data",
                            "PUT",
                            PATH);
        }
        assertThat(snapshot()).isEqualTo(before);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                .isZero();
    }

    @Test
    void legacyIncompleteMetadataRemainsConflictRatherThanInventingPublicationData() {
        var before = db.queryForMap("SELECT * FROM product_spu WHERE spu_id=301");
        status(409, () -> edit.update(ACTOR, "301", new Input("Legacy", null, null)));
        assertThat(db.queryForMap("SELECT * FROM product_spu WHERE spu_id=301")).isEqualTo(before);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                .isZero();
    }

    @Test
    void directDomainValidationRejectsEmptyDuplicateAndMalformedChanges() {
        var before = snapshot();
        for (Input input :
                List.of(
                        new Input(null, null, null),
                        new Input(null, null, List.of()),
                        new Input("  ", null, null),
                        new Input(null, -1, null),
                        new Input(null, 32768, null),
                        new Input(null, null, List.of(sku(RED, null, null))),
                        new Input(null, null, List.of(sku(RED, "1", null), sku(RED, null, 6))),
                        new Input(null, null, List.of(sku(RED, null, -1)))))
            status(400, () -> edit.update(ACTOR, SPU, input));
        status(400, () -> edit.update(ACTOR, SPU, null));
        for (String id : List.of("0", "01", "+1", "-1", "1.0", "9223372036854775808", " ")) {
            status(400, () -> edit.update(ACTOR, id, new Input("Invalid", null, null)));
            status(
                    400,
                    () ->
                            edit.update(
                                    ACTOR,
                                    SPU,
                                    new Input(null, null, List.of(sku(id, "1", null)))));
        }
        assertThat(snapshot()).isEqualTo(before);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                .isZero();
        verifyNoInteractions(ids);
    }

    @Test
    void auditFailureRollsBackProductAndSkuWrites() {
        var before = snapshot();
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_quick_edit_audit"
                        + " CHECK(action <> 'SPU_QUICK_UPDATE')");
        try {
            assertThatThrownBy(
                            () ->
                                    edit.update(
                                            ACTOR,
                                            SPU,
                                            new Input("Rollback", 5, List.of(sku(RED, "77", 8)))))
                    .isInstanceOf(DataAccessException.class);
            assertThat(snapshot()).isEqualTo(before);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                    .isZero();
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_quick_edit_audit");
        }
    }

    @Test
    void httpUsesOriginalPathExactPermissionAndNoContentResponse() {
        var response =
                request(
                        PATH,
                        "{\"spuId\":\""
                                + SPU
                                + "\",\"name\":\"HTTP edited\",\"skus\":[{\"skuId\":\""
                                + BLUE
                                + "\",\"price\":12.34}]}",
                        "merchant");
        assertThat(response.getStatusCode().value()).isEqualTo(204);
        assertThat(response.getBody()).isNull();
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(product()).containsEntry("name", "HTTP edited");
        assertThat(row(BLUE)).containsEntry("price_fen", 1234L);
        verify(access).require("Bearer merchant", "product:spu:update_data", "PUT", PATH);
    }

    @Test
    void strictHttpRejectsUnknownDuplicateNullCoercionAndTrailingInput() {
        var before = snapshot();
        String prefix = "{\"spuId\":\"" + SPU + "\",";
        for (String suffix :
                List.of(
                        "\"name\":null}",
                        "\"sortOrder\":null}",
                        "\"skus\":null}",
                        "\"name\":\"ok\",\"name\":\"duplicate\"}",
                        "\"name\":4}",
                        "\"sortOrder\":\"1\"}",
                        "\"sortOrder\":1.0}",
                        "\"sortOrder\":true}",
                        "\"shopId\":\"77\",\"name\":\"selector\"}",
                        "\"published\":false}",
                        "\"skus\":[]}",
                        "\"skus\":[null]}",
                        "\"skus\":[{\"skuId\":\"" + RED + "\",\"price\":\"1.23\"}]}",
                        "\"skus\":[{\"skuId\":\"" + RED + "\",\"price\":null}]}",
                        "\"skus\":[{\"skuId\":\"" + RED + "\",\"stock\":1.0}]}",
                        "\"skus\":[{\"skuId\":\"" + RED + "\",\"stock\":2147483648}]}",
                        "\"skus\":[{\"skuId\":\"" + RED + "\",\"marketPrice\":1}]}",
                        "\"skus\":[{\"skuId\":\"" + RED + "\",\"price\":1,\"price\":2}]}",
                        "\"name\":\"ok\"} {}")) {
            var response = request(PATH, prefix + suffix, "merchant");
            assertThat(response.getStatusCode().value()).as(suffix).isEqualTo(400);
        }
        for (String body :
                List.of(
                        "{}",
                        "[]",
                        "null",
                        "{\"spuId\":1,\"name\":\"x\"}",
                        "{\"spuId\":\"" + SPU + "\"}"))
            assertThat(request(PATH, body, "merchant").getStatusCode().value())
                    .as(body)
                    .isEqualTo(400);
        for (String query : List.of("?shopId=77", "?spuId=" + SPU, "?name=a&name=b"))
            assertThat(
                            request(PATH + query, prefix + "\"name\":\"Denied\"}", "merchant")
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        assertThat(snapshot()).isEqualTo(before);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                .isZero();
    }

    @Test
    void httpReauthorizesEveryCallAndRejectsOtherRealmsBeforeBodyValidation() {
        var before = snapshot();
        for (String token : new String[] {null, "member", "platform", "forbidden"}) {
            var response = request(PATH, "invalid json", token);
            assertThat(response.getStatusCode().value())
                    .isEqualTo("forbidden".equals(token) ? 403 : 401);
            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        }
        var body = Map.of("spuId", SPU, "name", "Retry");
        assertThat(request(PATH, body, "merchant").getStatusCode().value()).isEqualTo(204);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(access)
                .require("Bearer merchant", "product:spu:update_data", "PUT", PATH);
        assertThat(
                        request(PATH, Map.of("spuId", SPU, "name", "Should not write"), "merchant")
                                .getStatusCode()
                                .value())
                .isEqualTo(403);
        assertThat(product()).containsEntry("name", "Retry");
        verify(access, times(2)).require("Bearer merchant", "product:spu:update_data", "PUT", PATH);
        assertThat(row(RED)).isEqualTo(before.get(1));
    }

    @Test
    void stockValidationUsesCommittedStateAfterWaitingForCatalogLock() throws Exception {
        db.update("INSERT IGNORE INTO product_catalog_lock(shop_id) VALUES(0),(77)");
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var writer =
                    pool.submit(
                            () ->
                                    new TransactionTemplate(transactions)
                                            .execute(
                                                    status -> {
                                                        db.queryForObject(
                                                                "SELECT shop_id FROM"
                                                                    + " product_catalog_lock WHERE"
                                                                    + " shop_id=0 FOR UPDATE",
                                                                Long.class);
                                                        db.queryForObject(
                                                                "SELECT shop_id FROM"
                                                                    + " product_catalog_lock WHERE"
                                                                    + " shop_id=77 FOR UPDATE",
                                                                Long.class);
                                                        db.update(
                                                                "UPDATE product_sku SET"
                                                                    + " available_stock=10 WHERE"
                                                                    + " sku_id=?",
                                                                RED);
                                                        db.update(
                                                                "UPDATE product_spu SET"
                                                                        + " total_stock=17 WHERE"
                                                                        + " spu_id=?",
                                                                SPU);
                                                        locked.countDown();
                                                        try {
                                                            if (!release.await(
                                                                    10, TimeUnit.SECONDS))
                                                                throw new IllegalStateException(
                                                                        "Timed out waiting for test"
                                                                                + " release");
                                                        } catch (InterruptedException e) {
                                                            Thread.currentThread().interrupt();
                                                            throw new IllegalStateException(e);
                                                        }
                                                        return null;
                                                    }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var contender =
                    pool.submit(
                            () -> {
                                started.countDown();
                                status(
                                        409,
                                        () ->
                                                edit.update(
                                                        ACTOR,
                                                        SPU,
                                                        new Input(
                                                                "Must not write",
                                                                null,
                                                                List.of(sku(RED, "99", 8)))));
                            });
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> contender.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            contender.get(10, TimeUnit.SECONDS);
            assertThat(row(RED))
                    .containsEntry("available_stock", 10)
                    .containsEntry("price_fen", 1234L);
            assertThat(product()).containsEntry("name", "Before").containsEntry("total_stock", 17L);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class))
                    .isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
