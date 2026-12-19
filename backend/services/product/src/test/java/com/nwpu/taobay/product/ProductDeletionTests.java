package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.cart.MemberShoppingCart;
import com.nwpu.taobay.product.cart.MemberShoppingCart.Action;
import com.nwpu.taobay.product.cart.MemberShoppingCart.Change;
import com.nwpu.taobay.product.cart.MemberShoppingCart.Delivery;
import com.nwpu.taobay.product.common.*;
import com.nwpu.taobay.product.publication.ProductDeletion;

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

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@ActiveProfiles("product-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_deletion_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductDeletionTests {
    private static final String PATH = "/mall4cloud_product/admin/spu";
    private static final String SPU = "9007199254740993";
    private static final String RED = "9007199254740994";
    private static final String BLUE = "9007199254740995";
    private static final ProductActor MERCHANT = new ProductActor("9001", "77", "1");
    private static final ProductActor OTHER = new ProductActor("9002", "88", "1");
    private static final ProductPlatformActor PLATFORM = new ProductPlatformActor("9901", "1");
    @Autowired ProductDeletion deletion;
    @Autowired MemberShoppingCart cart;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired TestRestTemplate http;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean ProductAccess access;
    @MockitoBean ProductPlatformAccess platformAccess;
    @MockitoBean ProductIds ids;

    @BeforeEach
    void setup() {
        reset(access, platformAccess, ids);
        db.update("DELETE FROM product_member_cart_request");
        db.update("DELETE FROM product_member_cart_item");
        db.update("DELETE FROM product_spu_attr_reference");
        db.update("DELETE FROM product_sku");
        db.update("DELETE FROM product_spu");
        db.update("DELETE FROM product_catalog_audit");
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,shop_id,name,description,main_image,detail_images,thumbnails,published,basic_attributes,sales_attributes,total_stock)"
                    + " VALUES(?,77,'Product','Description','/main','[]','[]',TRUE,'[]','[]',12),(201,88,'Other','','[]','[]','[]',FALSE,NULL,NULL,NULL),(301,77,'Owned"
                    + " legacy','','[]','[]','[]',FALSE,NULL,NULL,NULL),(401,NULL,'Unowned"
                    + " legacy','','[]','[]','[]',FALSE,NULL,NULL,NULL)",
                SPU);
        db.update(
                "INSERT INTO"
                    + " product_sku(sku_id,spu_id,specs,price,price_fen,market_price_fen,available_stock)"
                    + " VALUES(?,?,'{\"Color\":\"red\"}',12.34,1234,2000,5),(?,?,'{\"Color\":\"blue\"}',23.45,2345,3000,7),(202,201,'{}',1,NULL,NULL,2),(302,301,'{}',1,NULL,NULL,2),(402,401,'{}',1,NULL,NULL,2)",
                RED,
                SPU,
                BLUE,
                SPU);
        db.update(
                "INSERT INTO product_spu_attr_reference(spu_id,attr_id,attr_source)"
                        + " VALUES(?,901,'PLATFORM'),(?,911,'MERCHANT'),(201,901,'PLATFORM')",
                SPU,
                SPU);
        doReturn(MERCHANT)
                .when(access)
                .require(eq("Bearer merchant"), anyString(), anyString(), anyString());
        doReturn(OTHER)
                .when(access)
                .require(eq("Bearer other"), anyString(), anyString(), anyString());
        doReturn(PLATFORM)
                .when(platformAccess)
                .require(eq("Bearer platform"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(access)
                .require(isNull(), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(platformAccess)
                .require(isNull(), anyString(), anyString(), anyString());
        for (String token : List.of("member", "platform"))
            doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                    .when(access)
                    .require(eq("Bearer " + token), anyString(), anyString(), anyString());
        for (String token : List.of("member", "merchant"))
            doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                    .when(platformAccess)
                    .require(eq("Bearer " + token), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(access)
                .require(eq("Bearer forbidden"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(platformAccess)
                .require(eq("Bearer forbidden"), anyString(), anyString(), anyString());
    }

    private long count(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private void status(int code, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(code));
    }

    private List<List<Map<String, Object>>> snapshot() {
        return List.of(
                db.queryForList("SELECT * FROM product_spu ORDER BY spu_id"),
                db.queryForList("SELECT * FROM product_sku ORDER BY sku_id"),
                db.queryForList(
                        "SELECT * FROM product_spu_attr_reference ORDER BY spu_id,attr_id"));
    }

    private JsonNode auditDetail() throws Exception {
        return json.readTree(
                db.queryForObject(
                        "SELECT detail FROM product_catalog_audit ORDER BY audit_id DESC LIMIT 1",
                        String.class));
    }

    private ResponseEntity<JsonNode> request(
            String query, String body, String token, String realm) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        if (realm != null) headers.set("X-Actor-Type", realm);
        return http.exchange(
                PATH + query, HttpMethod.DELETE, new HttpEntity<>(body, headers), JsonNode.class);
    }

    @Test
    void merchantDeletionRemovesOnlyTargetAndRecordsActualActorAndSkuIds() throws Exception {
        var other = db.queryForMap("SELECT * FROM product_spu WHERE spu_id=201");
        deletion.delete(MERCHANT, SPU);
        assertThat(count("product_spu")).isEqualTo(3);
        assertThat(count("product_sku")).isEqualTo(3);
        assertThat(
                        http.getForEntity(
                                        "/mall4cloud_product/ua/spu/prod_info?spuId=" + SPU,
                                        JsonNode.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(404);
        assertThat(db.queryForList("SELECT * FROM product_spu_attr_reference")).hasSize(1);
        assertThat(db.queryForMap("SELECT * FROM product_spu WHERE spu_id=201")).isEqualTo(other);
        assertThat(
                        db.queryForMap(
                                "SELECT staff_id,shop_id,action,target_id FROM"
                                        + " product_catalog_audit"))
                .containsEntry("staff_id", 9001L)
                .containsEntry("shop_id", 77L)
                .containsEntry("action", "SPU_DELETE")
                .containsEntry("target_id", Long.parseLong(SPU));
        assertThat(auditDetail().get("targetShopId").asText()).isEqualTo("77");
        assertThat(auditDetail().get("skuIds")).isEqualTo(json.valueToTree(List.of(RED, BLUE)));
        status(404, () -> deletion.delete(MERCHANT, SPU));
        assertThat(count("product_catalog_audit")).isEqualTo(1);
        verifyNoInteractions(ids);
    }

    @Test
    void ownershipIsRequiredButLegacySnapshotsDoNotBlockExplicitDeletion() throws Exception {
        var before = snapshot();
        status(404, () -> deletion.delete(OTHER, SPU));
        status(404, () -> deletion.delete(MERCHANT, "401"));
        status(404, () -> deletion.delete(MERCHANT, "999"));
        assertThat(snapshot()).isEqualTo(before);
        assertThat(count("product_catalog_audit")).isZero();
        deletion.delete(MERCHANT, "301");
        deletion.deletePlatform(PLATFORM, "201");
        deletion.deletePlatform(PLATFORM, "401");
        assertThat(count("product_spu")).isEqualTo(1);
        assertThat(count("product_catalog_audit")).isEqualTo(3);
        assertThat(
                        db.queryForList(
                                "SELECT staff_id,shop_id FROM product_catalog_audit WHERE"
                                        + " staff_id=9901"))
                .allSatisfy(row -> assertThat(row).containsEntry("shop_id", 0L))
                .hasSize(2);
        assertThat(auditDetail().get("targetShopId").isNull()).isTrue();
    }

    @Test
    void realSkuForeignKeyConflictRollsBackReferencesAndAllSkuDeletions() {
        var before = snapshot();
        db.execute(
                "CREATE TABLE deletion_order_reference(id BIGINT PRIMARY KEY,sku_id BIGINT NOT"
                        + " NULL,FOREIGN KEY(sku_id) REFERENCES product_sku(sku_id))");
        try {
            db.update("INSERT INTO deletion_order_reference VALUES(1,?)", BLUE);
            status(409, () -> deletion.delete(MERCHANT, SPU));
            assertThat(request("?spuId=" + SPU, null, "merchant", null).getStatusCode().value())
                    .isEqualTo(409);
            assertThat(snapshot()).isEqualTo(before);
            assertThat(count("product_catalog_audit")).isZero();
        } finally {
            db.execute("DROP TABLE deletion_order_reference");
        }
    }

    @Test
    void realProductForeignKeyConflictRollsBackAlreadyDeletedSkuAndAttributes() {
        var before = snapshot();
        db.execute(
                "CREATE TABLE deletion_product_reference(id BIGINT PRIMARY KEY,spu_id BIGINT NOT"
                        + " NULL,FOREIGN KEY(spu_id) REFERENCES product_spu(spu_id))");
        try {
            db.update("INSERT INTO deletion_product_reference VALUES(1,?)", SPU);
            status(409, () -> deletion.deletePlatform(PLATFORM, SPU));
            assertThat(
                            request("?spuId=" + SPU, null, "platform", "PLATFORM")
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(409);
            assertThat(snapshot()).isEqualTo(before);
            assertThat(count("product_catalog_audit")).isZero();
        } finally {
            db.execute("DROP TABLE deletion_product_reference");
        }
    }

    @Test
    void realAuditFailureRollsBackDeletionAndIsNotMisreportedAsReferenceConflict() {
        var before = snapshot();
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_deletion_audit"
                        + " CHECK(action <> 'SPU_DELETE')");
        try {
            assertThatThrownBy(() -> deletion.delete(MERCHANT, SPU))
                    .isInstanceOf(DataAccessException.class);
            assertThat(snapshot()).isEqualTo(before);
            assertThat(count("product_catalog_audit")).isZero();
            assertThat(
                            request("?spuId=" + SPU, null, "platform", "PLATFORM")
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(503);
            assertThat(snapshot()).isEqualTo(before);
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_deletion_audit");
        }
    }

    @Test
    void deletionPreservesCartSnapshotSelectionDeliveryAndDurableAddReceipt() {
        var input = new Change(Action.ADD, SPU, RED, null, 2, Delivery.PICKUP);
        var first = cart.change("1001", "delete-retry", input);
        var beforeItems = db.queryForList("SELECT * FROM product_member_cart_item");
        var beforeReceipts = db.queryForList("SELECT * FROM product_member_cart_request");
        deletion.delete(MERCHANT, SPU);
        assertThat(db.queryForList("SELECT * FROM product_member_cart_item"))
                .isEqualTo(beforeItems);
        assertThat(db.queryForList("SELECT * FROM product_member_cart_request"))
                .isEqualTo(beforeReceipts);
        var item = cart.info("1001").shops().get(0).items().get(0);
        assertThat(item.invalidReason()).isEqualTo("PRODUCT_MISSING");
        assertThat(item.valid()).isFalse();
        assertThat(item.name()).isEqualTo("Product");
        assertThat(item.specs()).containsEntry("Color", "red");
        assertThat(item.selected()).isTrue();
        assertThat(item.deliveryMethod()).isEqualTo(Delivery.PICKUP);
        assertThat(item.quantity()).isEqualTo(2);
        status(409, () -> cart.quote("1001"));
        assertThat(cart.change("1001", "delete-retry", input)).isEqualTo(first);
        assertThat(count("product_spu")).isEqualTo(3);
        assertThat(db.queryForList("SELECT * FROM product_member_cart_item"))
                .isEqualTo(beforeItems);
    }

    @Test
    void httpUsesExactOriginalPathPermissionRealmAndEmptyNoStoreResponse() {
        var response = request("?spuId=" + SPU, null, "merchant", null);
        assertThat(response.getStatusCode().value()).isEqualTo(204);
        assertThat(response.getBody()).isNull();
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        verify(access).require("Bearer merchant", "product:spu:delete", "DELETE", PATH);
        verifyNoInteractions(platformAccess);
        response = request("?spuId=201", null, "platform", "PLATFORM");
        assertThat(response.getStatusCode().value()).isEqualTo(204);
        verify(platformAccess).require("Bearer platform", "product:spu:delete", "DELETE", PATH);
        assertThat(request("?spuId=" + SPU, null, "merchant", "MERCHANT").getStatusCode().value())
                .isEqualTo(404);
        assertThat(count("product_catalog_audit")).isEqualTo(2);
    }

    @Test
    void directDomainRejectsNoncanonicalIdsWithoutMutation() {
        var before = snapshot();
        for (String id :
                new String[] {null, "", "0", "01", "+1", "-1", "1.0", "9223372036854775808", " "}) {
            status(400, () -> deletion.delete(MERCHANT, id));
            status(400, () -> deletion.deletePlatform(PLATFORM, id));
        }
        assertThat(snapshot()).isEqualTo(before);
        assertThat(count("product_catalog_audit")).isZero();
    }

    @Test
    void strictQueryIdsAndAnyNonemptyBodyAreRejectedWithoutMutation() {
        var before = snapshot();
        for (String query :
                List.of(
                        "",
                        "?spuId=",
                        "?spuId=0",
                        "?spuId=01",
                        "?spuId=-1",
                        "?spuId=1.0",
                        "?spuId=9223372036854775808",
                        "?spuId=" + SPU + "&spuId=" + SPU,
                        "?spuId=" + SPU + "&shopId=77",
                        "?shopId=77")) {
            var response = request(query, null, "merchant", null);
            assertThat(response.getStatusCode().value()).as(query).isEqualTo(400);
            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        }
        for (String body : List.of(" ", "{}", "null", "[]", "{\"spuId\":\"" + SPU + "\"}"))
            assertThat(
                            request("?spuId=" + SPU, body, "platform", "PLATFORM")
                                    .getStatusCode()
                                    .value())
                    .as(body)
                    .isEqualTo(400);
        assertThat(snapshot()).isEqualTo(before);
        assertThat(count("product_catalog_audit")).isZero();
    }

    @Test
    void liveAuthorizationPrecedesMalformedInputAndNeverFallsBackAcrossRealms() {
        for (String token : new String[] {null, "member", "platform", "forbidden"}) {
            var r = request("?unexpected=1", "{}", token, null);
            assertThat(r.getStatusCode().value()).isEqualTo("forbidden".equals(token) ? 403 : 401);
            assertThat(r.getHeaders().getCacheControl()).isEqualTo("no-store");
        }
        for (String token : new String[] {null, "member", "merchant", "forbidden"})
            assertThat(request("?unexpected=1", "{}", token, "PLATFORM").getStatusCode().value())
                    .isEqualTo("forbidden".equals(token) ? 403 : 401);
        assertThat(request("?spuId=" + SPU, null, "merchant", null).getStatusCode().value())
                .isEqualTo(204);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(access)
                .require("Bearer merchant", "product:spu:delete", "DELETE", PATH);
        assertThat(request("?spuId=" + SPU, null, "merchant", null).getStatusCode().value())
                .isEqualTo(403);
        verify(access, times(2)).require("Bearer merchant", "product:spu:delete", "DELETE", PATH);
        assertThat(count("product_catalog_audit")).isEqualTo(1);
    }

    private int rawRequest(
            String query,
            String body,
            String mediaType,
            String token,
            String realm,
            boolean streaming)
            throws Exception {
        var payload =
                streaming
                        ? java.net.http.HttpRequest.BodyPublishers.ofInputStream(
                                () ->
                                        new java.io.ByteArrayInputStream(
                                                body.getBytes(
                                                        java.nio.charset.StandardCharsets.UTF_8)))
                        : java.net.http.HttpRequest.BodyPublishers.ofString(body);
        var request =
                java.net.http.HttpRequest.newBuilder(
                                java.net.URI.create(http.getRootUri() + PATH + query))
                        .timeout(java.time.Duration.ofSeconds(10))
                        .header("Content-Type", mediaType)
                        .method("DELETE", payload);
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (realm != null) request.header("X-Actor-Type", realm);
        var client =
                java.net.http.HttpClient.newBuilder()
                        .version(java.net.http.HttpClient.Version.HTTP_1_1)
                        .build();
        return client.send(request.build(), java.net.http.HttpResponse.BodyHandlers.discarding())
                .statusCode();
    }

    @Test
    void formBodiesCannotSupplyOrSupplementTheQueryEvenWhenConsumedByFormFilter() throws Exception {
        var before = snapshot();
        for (boolean streaming : List.of(false, true)) {
            for (String query : List.of("", "?spuId=" + SPU)) {
                assertThat(
                                rawRequest(
                                        query,
                                        "spuId=" + SPU,
                                        "application/x-www-form-urlencoded",
                                        "merchant",
                                        null,
                                        streaming))
                        .isEqualTo(400);
                assertThat(
                                rawRequest(
                                        query,
                                        "spuId=" + SPU,
                                        "application/x-www-form-urlencoded",
                                        "platform",
                                        "PLATFORM",
                                        streaming))
                        .isEqualTo(400);
                assertThat(
                                rawRequest(
                                        query,
                                        "spuId=" + SPU,
                                        "application/x-www-form-urlencoded",
                                        null,
                                        null,
                                        streaming))
                        .isEqualTo(401);
            }
        }
        assertThat(snapshot()).isEqualTo(before);
        assertThat(count("product_catalog_audit")).isZero();
    }

    @Test
    void authenticationPrecedesBodyHandlingWithInvalidOrUnsupportedMediaTypes() throws Exception {
        var before = snapshot();
        for (String media :
                List.of(
                        "invalid",
                        "application/json; charset=not-a-charset",
                        "application/octet-stream")) {
            assertThat(rawRequest("?spuId=" + SPU, "{}", media, null, null, false)).isEqualTo(401);
            assertThat(rawRequest("?spuId=" + SPU, "{}", media, "forbidden", null, false))
                    .isEqualTo(403);
            assertThat(rawRequest("?spuId=" + SPU, "{}", media, "merchant", null, false))
                    .isEqualTo(400);
            assertThat(rawRequest("?spuId=" + SPU, "{}", media, null, "PLATFORM", false))
                    .isEqualTo(401);
            assertThat(rawRequest("?spuId=" + SPU, "{}", media, "forbidden", "PLATFORM", false))
                    .isEqualTo(403);
            assertThat(rawRequest("?spuId=" + SPU, "{}", media, "platform", "PLATFORM", false))
                    .isEqualTo(400);
        }
        assertThat(snapshot()).isEqualTo(before);
        assertThat(count("product_catalog_audit")).isZero();
    }

    @Test
    void deletionWaitsForGlobalLockThenAuditsLatestCommittedSkuSet() throws Exception {
        lockAndDelete(true);
    }

    @Test
    void deletionWaitsForShopLockThenAuditsLatestCommittedSkuSet() throws Exception {
        lockAndDelete(false);
    }

    private void lockAndDelete(boolean global) throws Exception {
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
                                                    s -> {
                                                        db.queryForObject(
                                                                "SELECT shop_id FROM"
                                                                    + " product_catalog_lock WHERE"
                                                                    + " shop_id=? FOR UPDATE",
                                                                Long.class,
                                                                global ? 0 : 77);
                                                        db.update(
                                                                "DELETE FROM product_sku WHERE"
                                                                        + " sku_id=?",
                                                                BLUE);
                                                        db.update(
                                                                "INSERT INTO"
                                                                    + " product_sku(sku_id,spu_id,specs,price,price_fen,available_stock)"
                                                                    + " VALUES(9007199254740996,?,'{}',1,100,2)",
                                                                SPU);
                                                        locked.countDown();
                                                        try {
                                                            if (!release.await(
                                                                    10, TimeUnit.SECONDS))
                                                                throw new IllegalStateException(
                                                                        "Lock release timeout");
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
                                deletion.deletePlatform(PLATFORM, SPU);
                            });
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> contender.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            contender.get(10, TimeUnit.SECONDS);
            assertThat(auditDetail().get("skuIds"))
                    .isEqualTo(json.valueToTree(List.of(RED, "9007199254740996")));
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM product_sku WHERE spu_id=?",
                                    Long.class,
                                    SPU))
                    .isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
