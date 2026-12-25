package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.attribute.ProductAttributes;
import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_attributes_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductAttributeTests {
    private static final String BASE = "/mall4cloud_product/admin/attr";
    private static final ProductActor A = new ProductActor("9101", "91", "1");
    private static final ProductActor B = new ProductActor("9201", "92", "1");
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;
    @Autowired ProductAttributes attributes;
    @MockitoBean ProductAccess access;
    @MockitoBean ProductIds ids;

    @BeforeEach
    void prepare() {
        reset(access, ids);
        db.update("DELETE FROM product_shop_attr WHERE shop_id IN (91,92)");
        db.update("DELETE FROM product_catalog_audit WHERE shop_id IN (91,92)");
        AtomicLong next = new AtomicLong(9007199254740993L);
        doAnswer(call -> Long.toString(next.getAndIncrement())).when(ids).next("attr");
        doReturn(A)
                .when(access)
                .require(eq("Bearer merchant-a"), anyString(), anyString(), anyString());
        doReturn(B)
                .when(access)
                .require(eq("Bearer merchant-b"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(access)
                .require(isNull(), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(access)
                .require(eq("Bearer member"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(access)
                .require(eq("Bearer forbidden"), anyString(), anyString(), anyString());
    }

    private static ProductAttributes.Input input(String name, String... values) {
        return new ProductAttributes.Input(name, "", List.of(values));
    }

    private org.springframework.http.ResponseEntity<JsonNode> request(
            HttpMethod method, String path, Object body, String token) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    @Test
    void realPersistenceKeepsLastDuplicatePositionAndSupportsUnicodeLimitsAndTenantNames() {
        String unicode = "😀".repeat(20);
        String id =
                attributes.create(
                        A,
                        new ProductAttributes.Input(
                                unicode, "😀".repeat(30), List.of("红", "蓝", "红")));
        assertThat(id).isEqualTo("9007199254740993");
        assertThat(attributes.get(A, id).values()).containsExactly("蓝", "红");
        assertThat(attributes.get(A, id).attrType()).isZero();
        assertThat(attributes.get(A, id).createdAt()).isNotNull();
        attributes.create(B, input(unicode, "其他"));
        assertThatThrownBy(() -> attributes.create(A, input(unicode, "其他")))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(attributes.page(A, "😀", 1, 10).total()).isEqualTo(1);
    }

    @Test
    void rejectsInvalidValuesAndLengthsBeforeAllocatingOrWriting() {
        for (var invalid :
                List.of(
                        input("", "v"),
                        input(" ", "v"),
                        input("x".repeat(21), "v"),
                        input("name"),
                        input("name", ""),
                        input("name", "  "),
                        input("name", "😀".repeat(21)),
                        new ProductAttributes.Input("name", "😀".repeat(31), List.of("v")))) {
            assertThatThrownBy(() -> attributes.create(A, invalid))
                    .isInstanceOf(ResponseStatusException.class);
        }
        assertThat(attributes.page(A, null, 1, 10).total()).isZero();
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "INSERT INTO"
                                            + " product_shop_attr(attr_id,shop_id,name,description,values_json)"
                                            + " VALUES(1,91,'n','','[]')"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "INSERT INTO"
                                            + " product_shop_attr(attr_id,shop_id,name,description,values_json)"
                                            + " VALUES(1,91,'n','','[123]')"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void tenantIsolationHoldsForGetUpdateDeleteAndShopList() {
        String id = attributes.create(A, input("Color", "Red"));
        assertThat(attributes.shopAttributes(B)).isEmpty();
        assertThatThrownBy(() -> attributes.get(B, id)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> attributes.update(B, id, input("Stolen", "Blue")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> attributes.delete(B, id))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(attributes.get(A, id).name()).isEqualTo("Color");
    }

    @Test
    void auditFailureRollsBackCreateUpdateAndDelete() {
        rejectAudit("ATTR_CREATE");
        try {
            assertThatThrownBy(() -> attributes.create(A, input("Color", "Red")))
                    .isInstanceOf(DataAccessException.class);
            assertThat(attributes.shopAttributes(A)).isEmpty();
        } finally {
            allowAudit();
        }
        String id = attributes.create(A, input("Color", "Red"));
        rejectAudit("ATTR_UPDATE");
        try {
            assertThatThrownBy(() -> attributes.update(A, id, input("Shade", "Blue")))
                    .isInstanceOf(DataAccessException.class);
            assertThat(attributes.get(A, id).name()).isEqualTo("Color");
        } finally {
            allowAudit();
        }
        rejectAudit("ATTR_DELETE");
        try {
            assertThatThrownBy(() -> attributes.delete(A, id))
                    .isInstanceOf(DataAccessException.class);
            assertThat(attributes.get(A, id).values()).containsExactly("Red");
        } finally {
            allowAudit();
        }
    }

    private void rejectAudit(String action) {
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_attr_audit CHECK(action <>"
                        + " '"
                        + action
                        + "')");
    }

    private void allowAudit() {
        db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_attr_audit");
    }

    @Test
    void httpContractsUseActualRoutesAndStringIdsAndRejectRealmAndTenantOverrides() {
        var body = Map.of("name", "Color", "values", List.of("Red", "Blue"));
        assertThat(request(HttpMethod.POST, BASE, body, null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(request(HttpMethod.POST, BASE, body, "member").getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(request(HttpMethod.POST, BASE, body, "forbidden").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        var create = request(HttpMethod.POST, BASE, body, "merchant-a");
        assertThat(create.getStatusCode()).isEqualTo(HttpStatus.OK);
        String id = create.getBody().path("attrId").textValue();
        assertThat(id).isEqualTo("9007199254740993");
        verify(access).require("Bearer merchant-a", "product:attr:create", "POST", BASE);
        var get = request(HttpMethod.GET, BASE + "?attrId=" + id, null, "merchant-a");
        assertThat(get.getBody().path("attrType").intValue()).isZero();
        assertThat(get.getBody().path("attrId").isTextual()).isTrue();
        verify(access).require("Bearer merchant-a", "product:attr:read", "GET", BASE);
        assertThat(
                        request(HttpMethod.GET, BASE + "?attrId=" + id, null, "merchant-b")
                                .getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(
                        request(HttpMethod.GET, BASE + "/get_shop_attrs", null, "merchant-a")
                                .getBody()
                                .size())
                .isEqualTo(1);
        verify(access)
                .require("Bearer merchant-a", "product:attr:list", "GET", BASE + "/get_shop_attrs");
        var page = request(HttpMethod.GET, BASE + "/page", null, "merchant-a").getBody();
        assertThat(page.path("page").intValue()).isEqualTo(1);
        assertThat(page.path("size").intValue()).isEqualTo(10);
        verify(access).require("Bearer merchant-a", "product:attr:page", "GET", BASE + "/page");
        assertThat(
                        request(HttpMethod.GET, BASE + "/page?shopId=92", null, "merchant-a")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(
                                        HttpMethod.POST,
                                        BASE,
                                        Map.of("name", "n", "values", List.of("v"), "shopId", "92"),
                                        "merchant-a")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(
                                        HttpMethod.POST,
                                        BASE,
                                        Map.of("name", "n", "values", List.of(1)),
                                        "merchant-a")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        BASE,
                                        Map.of("attrId", 1, "name", "n", "values", List.of("v")),
                                        "merchant-a")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        BASE,
                                        Map.of(
                                                "attrId",
                                                id,
                                                "name",
                                                "Color",
                                                "values",
                                                List.of("Red", "Blue")),
                                        "merchant-a")
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(
                        request(HttpMethod.DELETE, BASE + "?attrId=" + id, null, "merchant-a")
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_catalog_audit WHERE shop_id=91",
                                Integer.class))
                .isEqualTo(3);
    }

    @Test
    void rejectsQueryParametersOnWritesWithoutChangingStoredAttributes() {
        String id = attributes.create(A, input("Color", "Red"));
        var create = Map.of("name", "Injected", "values", List.of("Blue"));
        var update = Map.of("attrId", id, "name", "Injected", "values", List.of("Blue"));
        for (String query : List.of("?shopId=92", "?name=a&name=b", "?attrId=" + id)) {
            assertThat(request(HttpMethod.POST, BASE + query, create, "merchant-a").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(request(HttpMethod.PUT, BASE + query, update, "merchant-a").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(attributes.shopAttributes(A)).hasSize(1);
        assertThat(attributes.get(A, id).name()).isEqualTo("Color");
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_catalog_audit WHERE shop_id=91",
                                Integer.class))
                .isEqualTo(1);
    }

    @Test
    void slowLeafAllocationDoesNotHoldShopLockAgainstExistingAttributeWrites() throws Exception {
        String id = attributes.create(A, input("Color", "Red"));
        var allocating = new CountDownLatch(1);
        var releaseLeaf = new CountDownLatch(1);
        doAnswer(
                        call -> {
                            allocating.countDown();
                            if (!releaseLeaf.await(10, TimeUnit.SECONDS))
                                throw new IllegalStateException("Leaf fixture timed out");
                            return "9007199254740994";
                        })
                .when(ids)
                .next("attr");
        var executor = Executors.newFixedThreadPool(2);
        var create = executor.submit(() -> attributes.create(A, input("Size", "M")));
        try {
            assertThat(allocating.await(5, TimeUnit.SECONDS)).isTrue();
            var update = executor.submit(() -> attributes.update(A, id, input("Shade", "Blue")));
            // Leaf is deliberately still blocked: a write using the same real MySQL tenant lock
            // must finish.
            update.get(3, TimeUnit.SECONDS);
            assertThat(create.isDone()).isFalse();
            assertThat(attributes.get(A, id).name()).isEqualTo("Shade");
            releaseLeaf.countDown();
            assertThat(create.get(5, TimeUnit.SECONDS)).isEqualTo("9007199254740994");
        } finally {
            releaseLeaf.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void filtersNameLiterallyAndReturnsEmptyLargePages() {
        attributes.create(A, input("100% cotton", "v"));
        attributes.create(A, input("Other", "v"));
        assertThat(attributes.page(A, "%", 1, 10).total()).isEqualTo(1);
        assertThat(attributes.page(A, null, Integer.MAX_VALUE, 100).records()).isEmpty();
        assertThat(
                        request(HttpMethod.GET, BASE + "/page?page=0", null, "merchant-a")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(HttpMethod.GET, BASE + "/page?size=101", null, "merchant-a")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
