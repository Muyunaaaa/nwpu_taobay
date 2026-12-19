package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.category.ProductCategories;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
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
import java.util.concurrent.atomic.AtomicLong;

@ActiveProfiles("product-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_category_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductCategoryTests {
    @Autowired ProductCategories categories;
    @Autowired CatalogLock lock;
    @Autowired JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean ProductAccess access;
    @MockitoBean ProductIds ids;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean JdbcTemplate observedDb;
    final ProductActor actor = new ProductActor("1001", "101", "1");
    final ProductActor other = new ProductActor("1002", "102", "1");
    final AtomicLong sequence = new AtomicLong(9007199254740993L);

    @BeforeEach
    void setup() {
        db.update("DELETE FROM product_spu WHERE spu_id BETWEEN 7001 AND 7009");
        // This test owns the isolated category schema; remove children before their parents.
        var levels =
                db.queryForList(
                        "SELECT DISTINCT level FROM product_category ORDER BY level DESC",
                        Integer.class);
        for (int level : levels) db.update("DELETE FROM product_category WHERE level=?", level);
        db.update("DELETE FROM product_catalog_audit");
        sequence.set(9007199254740993L);
        when(ids.next("category")).thenAnswer(i -> Long.toString(sequence.getAndIncrement()));
        when(access.require(any(), any(), any(), any())).thenReturn(actor);
    }

    ProductCategories.CategoryInput input(String parent, String name) {
        return new ProductCategories.CategoryInput(parent, name, "/category.jpg", "", 1);
    }

    ProductCategories.Category root() {
        return categories.create(actor, input("0", "Root"));
    }

    void product(int id, ProductActor owner, String category) {
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,name,description,detail_images,thumbnails,published,shop_id,shop_category_id)"
                    + " VALUES (?,?,'',JSON_ARRAY(),JSON_ARRAY(),TRUE,?,?)",
                id,
                "Category product",
                owner.shopId(),
                category);
    }

    @Test
    void supportsShopHierarchyBeyondThreeLevelsAndBoundedPaging() {
        var first = root();
        var second = categories.create(actor, input(first.categoryId(), "Second"));
        var third = categories.create(actor, input(second.categoryId(), "Third"));
        var fourth = categories.create(actor, input(third.categoryId(), "Fourth"));
        assertThat(fourth.level()).isEqualTo(3);
        assertThat(fourth.path())
                .containsExactly(
                        first.categoryId(),
                        second.categoryId(),
                        third.categoryId(),
                        fourth.categoryId());
        assertThat(first.categoryId()).isEqualTo("9007199254740993");
        assertThat(
                        categories
                                .shopCategories(actor)
                                .get(0)
                                .children()
                                .get(0)
                                .category()
                                .categoryId())
                .isEqualTo(second.categoryId());
        assertThat(categories.children(actor, first.categoryId(), false, 1, 10).records())
                .extracting(ProductCategories.Category::categoryId)
                .containsExactly(second.categoryId());
        assertThat(
                        categories
                                .children(actor, first.categoryId(), false, Integer.MAX_VALUE, 100)
                                .records())
                .isEmpty();
    }

    @Test
    void tenantBoundariesCoverParentsReadsUpdatesDeletesAndStatus() {
        var first = root();
        assertThat(categories.shopCategories(other)).isEmpty();
        assertThatThrownBy(
                        () -> categories.create(other, input(first.categoryId(), "Foreign parent")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> categories.find(other, first.categoryId()))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () -> categories.update(other, first.categoryId(), input("0", "Foreign")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> categories.status(other, first.categoryId(), 0))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> categories.delete(other, first.categoryId()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(categories.find(actor, first.categoryId()).name()).isEqualTo("Root");
    }

    @Test
    void rejectsCyclesAndMovesWithChildrenButAllowsLeafMoves() {
        var first = root();
        var child = categories.create(actor, input(first.categoryId(), "Child"));
        var target = categories.create(actor, input("0", "Target"));
        assertThatThrownBy(
                        () ->
                                categories.update(
                                        actor,
                                        first.categoryId(),
                                        input(first.categoryId(), "Self")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                categories.update(
                                        actor,
                                        first.categoryId(),
                                        input(child.categoryId(), "Cycle")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                categories.update(
                                        actor,
                                        first.categoryId(),
                                        input(target.categoryId(), "Move subtree")))
                .isInstanceOf(ResponseStatusException.class);
        var moved =
                categories.update(actor, child.categoryId(), input(target.categoryId(), "Moved"));
        assertThat(moved.path()).containsExactly(target.categoryId(), child.categoryId());
        categories.delete(actor, first.categoryId());
        assertThatThrownBy(() -> categories.find(actor, first.categoryId()))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void disablingParentUnpublishesEntireSubtreeOnlyInCurrentShopAndNeverRepublishes() {
        var first = root();
        var child = categories.create(actor, input(first.categoryId(), "Child"));
        var unrelated = categories.create(actor, input("0", "Unrelated"));
        var foreign = categories.create(other, input("0", "Foreign"));
        product(7001, actor, first.categoryId());
        product(7002, actor, child.categoryId());
        product(7003, actor, unrelated.categoryId());
        product(7004, other, foreign.categoryId());
        categories.status(actor, first.categoryId(), 0);
        assertThat(
                        db.queryForList(
                                "SELECT spu_id FROM product_spu WHERE spu_id BETWEEN 7001 AND 7004"
                                        + " AND published=TRUE ORDER BY spu_id",
                                Integer.class))
                .containsExactly(7003, 7004);
        assertThat(categories.find(actor, child.categoryId()).status()).isEqualTo(1);
        assertThat(categories.find(actor, child.categoryId()).effectiveStatus()).isZero();
        categories.status(actor, first.categoryId(), 1);
        assertThat(categories.find(actor, child.categoryId()).effectiveStatus()).isEqualTo(1);
        assertThat(
                        db.queryForObject(
                                "SELECT published FROM product_spu WHERE spu_id=7002",
                                Boolean.class))
                .isFalse();
        categories.status(actor, child.categoryId(), 0);
        categories.status(actor, first.categoryId(), 0);
        categories.status(actor, first.categoryId(), 1);
        assertThat(categories.find(actor, child.categoryId()).effectiveStatus()).isZero();
    }

    @Test
    void movingPublishedLeafUnderDisabledParentUnpublishesItsProducts() {
        var first = root();
        var child = categories.create(actor, input("0", "Leaf"));
        product(7001, actor, child.categoryId());
        categories.status(actor, first.categoryId(), 0);
        categories.update(actor, child.categoryId(), input(first.categoryId(), "Moved"));
        assertThat(
                        db.queryForObject(
                                "SELECT published FROM product_spu WHERE spu_id=7001",
                                Boolean.class))
                .isFalse();
    }

    @Test
    void deleteRejectsChildrenAndAllReferencedProducts() {
        var first = root();
        var child = categories.create(actor, input(first.categoryId(), "Child"));
        assertThatThrownBy(() -> categories.delete(actor, first.categoryId()))
                .isInstanceOf(ResponseStatusException.class);
        product(7001, actor, child.categoryId());
        categories.status(actor, child.categoryId(), 0);
        assertThatThrownBy(() -> categories.delete(actor, child.categoryId()))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void platformProvisioningHasThreeLevelsAndCannotBeChangedByMerchant() {
        var first = categories.provisionPlatform("9001", input("0", "Platform"));
        var second = categories.provisionPlatform("9001", input(first.categoryId(), "Second"));
        var third = categories.provisionPlatform("9001", input(second.categoryId(), "Third"));
        assertThatThrownBy(
                        () ->
                                categories.provisionPlatform(
                                        "9001", input(third.categoryId(), "Fourth")))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(categories.platformCategories().get(0).category().shopId()).isEqualTo("0");
        assertThat(categories.children(actor, "0", true, 1, 10).records()).hasSize(1);
        assertThatThrownBy(() -> categories.update(actor, first.categoryId(), input("0", "Stolen")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> categories.status(actor, first.categoryId(), 0))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> categories.delete(actor, first.categoryId()))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void validatesNamesImagesSortAndStatusBeforeWriting() {
        assertThatThrownBy(
                        () ->
                                categories.create(
                                        actor,
                                        new ProductCategories.CategoryInput(
                                                "0", " ", "/ok", "", 1)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                categories.create(
                                        actor,
                                        new ProductCategories.CategoryInput("0", "ok", "", "", 1)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                categories.create(
                                        actor,
                                        new ProductCategories.CategoryInput(
                                                "0", "ok", "/ok", "", -1)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> categories.create(actor, input("0", "x".repeat(256))))
                .isInstanceOf(ResponseStatusException.class);
        var valid = categories.create(actor, input("0", "😀".repeat(255)));
        assertThat(valid.name().codePointCount(0, valid.name().length())).isEqualTo(255);
        assertThatThrownBy(() -> categories.status(actor, valid.categoryId(), 2))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void auditFailureRollsBackStatusAndProductUnpublishing() {
        var first = root();
        product(7001, actor, first.categoryId());
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_category_status"
                        + " CHECK(action <> 'CATEGORY_STATUS')");
        try {
            assertThatThrownBy(() -> categories.status(actor, first.categoryId(), 0))
                    .isInstanceOf(RuntimeException.class);
            assertThat(categories.find(actor, first.categoryId()).status()).isEqualTo(1);
            assertThat(
                            db.queryForObject(
                                    "SELECT published FROM product_spu WHERE spu_id=7001",
                                    Boolean.class))
                    .isTrue();
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_category_status");
        }
    }

    @Test
    void strictHttpPayloadAndExactPermissionPaths() {
        var request = Map.of("name", "HTTP category", "image", "/http.jpg");
        var result =
                http.postForEntity("/mall4cloud_product/admin/category", request, JsonNode.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody().path("parentId").textValue()).isEqualTo("0");
        assertThat(result.getBody().path("sortOrder").intValue()).isEqualTo(1);
        org.mockito.Mockito.verify(access)
                .require(
                        null,
                        "product:category:create",
                        "POST",
                        "/mall4cloud_product/admin/category");
        for (var field : List.of("shopId", "scope", "level", "path", "status", "categoryId")) {
            var invalid = new java.util.HashMap<String, Object>(request);
            invalid.put(field, "1");
            assertThat(
                            http.postForEntity(
                                            "/mall4cloud_product/admin/category",
                                            invalid,
                                            String.class)
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        }
        var invalid = new java.util.HashMap<String, Object>(request);
        invalid.put("parentId", 42);
        assertThat(
                        http.postForEntity(
                                        "/mall4cloud_product/admin/category", invalid, String.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
    }

    @Test
    void eachCategoryReadUsesItsOwnPermissionCodeAndExactPath() {
        var category = root();
        String base = "/mall4cloud_product/admin/category";
        for (var route :
                Map.of(
                                "", "product:category:read",
                                "/shop_categories", "product:category:list",
                                "/platform_categories", "product:category:platform-list",
                                "/get_list_by_parent_id", "product:category:children")
                        .entrySet()) {
            String path = base + route.getKey();
            String query = route.getKey().isEmpty() ? "?categoryId=" + category.categoryId() : "";
            assertThat(http.getForEntity(path + query, String.class).getStatusCode().value())
                    .isEqualTo(200);
            org.mockito.Mockito.verify(access).require(null, route.getValue(), "GET", path);
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(25)
    void simultaneousStatusWritesSerializeAndAuditTheirActualBeforeState() throws Exception {
        var first = root();
        product(7001, actor, first.categoryId());
        var pool = Executors.newFixedThreadPool(3);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var attempted = new CountDownLatch(2);
        try {
            var blocker =
                    pool.submit(
                            () ->
                                    new TransactionTemplate(transactions)
                                            .executeWithoutResult(
                                                    status -> {
                                                        lock.acquire(actor.shopId());
                                                        locked.countDown();
                                                        await(release);
                                                    }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            doAnswer(
                            invocation -> {
                                attempted.countDown();
                                return invocation.callRealMethod();
                            })
                    .when(observedDb)
                    .update(
                            org.mockito.ArgumentMatchers.startsWith(
                                    "INSERT INTO product_catalog_lock"),
                            org.mockito.ArgumentMatchers.any(Object[].class));
            var one = pool.submit(() -> categories.status(actor, first.categoryId(), 0));
            var two = pool.submit(() -> categories.status(actor, first.categoryId(), 0));
            assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> one.get(100, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            assertThatThrownBy(() -> two.get(100, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            release.countDown();
            blocker.get(5, TimeUnit.SECONDS);
            one.get(5, TimeUnit.SECONDS);
            two.get(5, TimeUnit.SECONDS);
            var audit =
                    db.queryForList(
                            "SELECT detail FROM product_catalog_audit WHERE"
                                    + " action='CATEGORY_STATUS' ORDER BY audit_id",
                            String.class);
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            assertThat(mapper.readTree(audit.get(0)).at("/before/status").intValue()).isEqualTo(1);
            assertThat(mapper.readTree(audit.get(1)).at("/before/status").intValue()).isZero();
            assertThat(
                            db.queryForObject(
                                    "SELECT published FROM product_spu WHERE spu_id=7001",
                                    Boolean.class))
                    .isFalse();
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS))
                throw new AssertionError("Transaction release timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void auditFailureRollsBackCategoryCreation() {
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_category_create"
                        + " CHECK(action <> 'CATEGORY_CREATE')");
        try {
            assertThatThrownBy(this::root).isInstanceOf(RuntimeException.class);
            assertThat(categories.shopCategories(actor)).isEmpty();
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_category_create");
        }
    }

    @Test
    void boundsTreeDepthAndSerializesDeepestSupportedTree() {
        var nodes = new java.util.ArrayList<ProductCategories.Category>();
        var current = root();
        nodes.add(current);
        for (int depth = 1; depth < 32; depth++) {
            current = categories.create(actor, input(current.categoryId(), "Level " + depth));
            nodes.add(current);
        }
        String deepest = current.categoryId();
        assertThatThrownBy(() -> categories.create(actor, input(deepest, "Too deep")))
                .isInstanceOf(ResponseStatusException.class);
        var movable = categories.create(actor, input("0", "Movable"));
        assertThatThrownBy(
                        () ->
                                categories.update(
                                        actor, movable.categoryId(), input(deepest, "Too deep")))
                .isInstanceOf(ResponseStatusException.class);
        var response =
                http.getForEntity(
                        "/mall4cloud_product/admin/category/shop_categories", JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(nodes.get(31).level()).isEqualTo(31);
        categories.status(actor, nodes.get(10).categoryId(), 0);
        var tree = categories.shopCategories(actor).get(0);
        for (int depth = 0; depth < 32; depth++) {
            assertThat(tree.category().effectiveStatus()).isEqualTo(depth < 10 ? 1 : 0);
            if (depth < 31) tree = tree.children().get(0);
        }
        assertThat(categories.find(actor, deepest).effectiveStatus()).isZero();
        assertThat(
                        categories
                                .children(actor, nodes.get(30).categoryId(), false, 1, 10)
                                .records()
                                .get(0)
                                .effectiveStatus())
                .isZero();
    }

    @Test
    void databaseReadFailureReturnsUnavailableWithoutLeakingSql() {
        var category = root();
        org.mockito.Mockito.doThrow(
                        new org.springframework.dao.DataAccessResourceFailureException(
                                "private SQL connection details"))
                .when(observedDb)
                .query(
                        org.mockito.ArgumentMatchers.startsWith(
                                "SELECT c.* FROM product_category c"),
                        org.mockito.ArgumentMatchers
                                .<org.springframework.jdbc.core.RowMapper<Object>>any(),
                        org.mockito.ArgumentMatchers.any(Object[].class));
        var response =
                http.getForEntity(
                        "/mall4cloud_product/admin/category?categoryId=" + category.categoryId(),
                        String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody() == null ? "" : response.getBody())
                .doesNotContain("private SQL");
    }

    @Test
    void treeReadsOnceAndSelectedReadsUseOnlyPrimaryKeyAncestors() {
        var first = root();
        var child = categories.create(actor, input(first.categoryId(), "Child"));
        categories.status(actor, first.categoryId(), 0);
        org.mockito.Mockito.clearInvocations(observedDb);
        assertThat(
                        categories
                                .shopCategories(actor)
                                .get(0)
                                .children()
                                .get(0)
                                .category()
                                .effectiveStatus())
                .isZero();
        var queries =
                org.mockito.Mockito.mockingDetails(observedDb).getInvocations().stream()
                        .filter(
                                i ->
                                        i.getMethod().getName().equals("query")
                                                && i.getArguments().length == 3
                                                && i.getArgument(0) instanceof String
                                                && i.getMethod().getParameterTypes()[1]
                                                        == org.springframework.jdbc.core.RowMapper
                                                                .class)
                        .map(i -> (String) i.getArgument(0))
                        .filter(sql -> sql.startsWith("SELECT c.*"))
                        .toList();
        assertThat(queries)
                .hasSize(1)
                .allSatisfy(sql -> assertThat(sql).doesNotContain("JSON_CONTAINS", "NOT EXISTS"));
        org.mockito.Mockito.clearInvocations(observedDb);
        assertThat(categories.find(actor, child.categoryId()).effectiveStatus()).isZero();
        var ancestorQueries =
                org.mockito.Mockito.mockingDetails(observedDb).getInvocations().stream()
                        .filter(
                                i ->
                                        i.getMethod().getName().equals("query")
                                                && i.getArguments().length == 2
                                                && i.getArgument(0)
                                                        instanceof
                                                        org.springframework.jdbc.core.SqlProvider
                                                && i.getMethod().getParameterTypes()[1]
                                                        == org.springframework.jdbc.core.RowMapper
                                                                .class)
                        .map(
                                i ->
                                        ((org.springframework.jdbc.core.SqlProvider)
                                                        i.getArgument(0))
                                                .getSql())
                        .toList();
        assertThat(ancestorQueries)
                .hasSize(1)
                .allSatisfy(
                        sql ->
                                assertThat(sql)
                                        .contains("shop_id=? AND category_id IN (?, ?)")
                                        .doesNotContain("JSON_CONTAINS"));
    }

    @Test
    void allocatesLeafBeforeTakingShopLock() {
        org.mockito.Mockito.clearInvocations(ids, observedDb);
        root();
        var order = org.mockito.Mockito.inOrder(ids, observedDb);
        order.verify(ids).next("category");
        order.verify(observedDb)
                .update(
                        org.mockito.ArgumentMatchers.startsWith("INSERT INTO product_catalog_lock"),
                        org.mockito.ArgumentMatchers.any(Object[].class));
    }

    @Test
    void databaseWriteFailureReturnsUnavailableAndRollsBack() {
        var category = root();
        product(7001, actor, category.categoryId());
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_http_category_status"
                        + " CHECK(action <> 'CATEGORY_STATUS')");
        try {
            var result =
                    http.exchange(
                            "/mall4cloud_product/admin/category/category_enable_or_disable",
                            org.springframework.http.HttpMethod.PUT,
                            new org.springframework.http.HttpEntity<>(
                                    Map.of("categoryId", category.categoryId(), "status", 0)),
                            String.class);
            assertThat(result.getStatusCode().value()).isEqualTo(503);
            assertThat(categories.find(actor, category.categoryId()).status()).isEqualTo(1);
            assertThat(
                            db.queryForObject(
                                    "SELECT published FROM product_spu WHERE spu_id=7001",
                                    Boolean.class))
                    .isTrue();
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_http_category_status");
        }
    }
}
