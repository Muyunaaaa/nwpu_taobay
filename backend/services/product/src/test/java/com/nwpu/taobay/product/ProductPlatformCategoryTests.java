package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.category.ProductCategories;
import com.nwpu.taobay.product.common.*;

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
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

@ActiveProfiles("product-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_platform_category_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductPlatformCategoryTests {
    static final String BASE = "/mall4cloud_product/admin/category";
    static final ProductPlatformActor PLATFORM = new ProductPlatformActor("8190001", "1");
    static final ProductActor MERCHANT = new ProductActor("8190002", "819", "1");
    @Autowired ProductCategories categories;
    @Autowired JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @MockitoBean ProductPlatformAccess platformAccess;
    @MockitoBean ProductAccess access;
    @MockitoBean ProductIds ids;

    @BeforeEach
    void setup() {
        reset(platformAccess, access, ids);
        db.update(
                "DELETE FROM product_brand_category WHERE category_id BETWEEN 8100000 AND 8199999");
        db.update(
                "DELETE FROM product_platform_attr_category WHERE category_id BETWEEN 8100000 AND"
                        + " 8199999");
        db.update("DELETE FROM product_brand WHERE brand_id=8199002");
        db.update("DELETE FROM product_platform_attr WHERE attr_id=8199001");
        db.update("DELETE FROM product_sku WHERE spu_id BETWEEN 8198000 AND 8198999");
        db.update("DELETE FROM product_spu WHERE spu_id BETWEEN 8198000 AND 8198999");
        db.update(
                "UPDATE product_category SET parent_id=NULL WHERE category_id BETWEEN 8100000 AND"
                        + " 8199999");
        db.update("DELETE FROM product_category WHERE category_id BETWEEN 8100000 AND 8199999");
        db.update("DELETE FROM product_catalog_audit WHERE staff_id IN(8190001,8190002)");
        AtomicLong next = new AtomicLong(8100000);
        doAnswer(c -> Long.toString(next.getAndIncrement())).when(ids).next("category");
        doReturn(PLATFORM)
                .when(platformAccess)
                .require(eq("Bearer platform"), anyString(), anyString(), anyString());
        doReturn(MERCHANT)
                .when(access)
                .require(eq("Bearer merchant"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(platformAccess)
                .require(eq("Bearer merchant"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(access)
                .require(eq("Bearer platform"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(platformAccess)
                .require(isNull(), anyString(), anyString(), anyString());
    }

    @AfterEach
    void cleanupFixtures() {
        db.update(
                "DELETE FROM product_brand_category WHERE category_id BETWEEN 8100000 AND 8199999");
        db.update(
                "DELETE FROM product_platform_attr_category WHERE category_id BETWEEN 8100000 AND"
                        + " 8199999");
        db.update("DELETE FROM product_brand WHERE brand_id=8199002");
        db.update("DELETE FROM product_platform_attr WHERE attr_id=8199001");
        db.update("DELETE FROM product_sku WHERE spu_id BETWEEN 8198000 AND 8198999");
        db.update("DELETE FROM product_spu WHERE spu_id BETWEEN 8198000 AND 8198999");
        db.update(
                "UPDATE product_category SET parent_id=NULL WHERE category_id BETWEEN 8100000 AND"
                        + " 8199999");
        db.update("DELETE FROM product_category WHERE category_id BETWEEN 8100000 AND 8199999");
    }

    ProductCategories.CategoryInput input(String parent, String name) {
        return new ProductCategories.CategoryInput(parent, name, "/image", "", 1);
    }

    String create(String parent, String name) {
        return categories.createPlatform(PLATFORM, input(parent, name)).categoryId();
    }

    void status404(Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }

    void status409(Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }

    void spu(long spu, long shop, String category) {
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,name,description,detail_images,thumbnails,published,shop_id,platform_category_id)"
                    + " VALUES(?,'Fixture','',JSON_ARRAY(),JSON_ARRAY(),TRUE,?,?)",
                spu,
                shop,
                category);
    }

    boolean published(long spu) {
        return db.queryForObject(
                "SELECT published FROM product_spu WHERE spu_id=?", Boolean.class, spu);
    }

    ResponseEntity<JsonNode> request(
            HttpMethod method, String path, Object body, String token, String realm) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        if (realm != null) headers.set("X-Actor-Type", realm);
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    @Test
    void platformAllowsThreeLevelsButRejectsFourthAndMerchantParents() {
        String root = create("0", "Root"),
                second = create(root, "Second"),
                third = create(second, "Third"),
                other = create("0", "Other");
        assertThat(categories.findPlatform(third).level()).isEqualTo(2);
        assertThat(categories.findPlatform(third).path()).containsExactly(root, second, third);
        assertThatThrownBy(() -> create(third, "Fourth"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> categories.updatePlatform(PLATFORM, other, input(third, "Fourth")))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        String merchant = categories.create(MERCHANT, input("0", "Merchant root")).categoryId();
        status404(() -> create(merchant, "Cross realm"));
        status404(() -> categories.updatePlatform(PLATFORM, other, input(merchant, "Cross realm")));
        status404(() -> categories.findPlatform(merchant));
        status404(() -> categories.deletePlatform(PLATFORM, merchant));
        assertThat(categories.platformChildren(root, 1, 10).records())
                .extracting(ProductCategories.Category::categoryId)
                .containsExactly(second);
        assertThat(categories.shopCategoriesForPlatform("819"))
                .extracting(t -> t.category().categoryId())
                .containsExactly(merchant);
    }

    @Test
    void ancestorUnpublishCrossesMerchantBoundariesAndReenableDoesNotRepublish() {
        String root = create("0", "Root"),
                child = create(root, "Child"),
                grandchild = create(child, "Grandchild"),
                unrelated = create("0", "Unrelated");
        spu(8198001, 801, child);
        spu(8198002, 802, grandchild);
        spu(8198003, 803, unrelated);
        categories.statusPlatform(PLATFORM, root, 0);
        assertThat(published(8198001)).isFalse();
        assertThat(published(8198002)).isFalse();
        assertThat(published(8198003)).isTrue();
        assertThat(categories.findPlatform(grandchild).status()).isEqualTo(1);
        assertThat(categories.findPlatform(grandchild).effectiveStatus()).isZero();
        categories.statusPlatform(PLATFORM, root, 1);
        assertThat(published(8198001)).isFalse();
        assertThat(published(8198002)).isFalse();
    }

    @Test
    void movingLeafToDisabledAncestorUnpublishesProductsAcrossShops() {
        String disabled = create("0", "Disabled"), leaf = create("0", "Leaf");
        categories.statusPlatform(PLATFORM, disabled, 0);
        spu(8198001, 801, leaf);
        spu(8198002, 802, leaf);
        categories.updatePlatform(PLATFORM, leaf, input(disabled, "Moved"));
        assertThat(categories.findPlatform(leaf).effectiveStatus()).isZero();
        assertThat(published(8198001)).isFalse();
        assertThat(published(8198002)).isFalse();
        categories.statusPlatform(PLATFORM, disabled, 1);
        assertThat(published(8198001)).isFalse();
    }

    @Test
    void deletionRejectsChildrenProductsAttributesAndBrands() {
        String root = create("0", "Root"), child = create(root, "Child");
        status409(() -> categories.deletePlatform(PLATFORM, root));
        spu(8198001, 801, child);
        status409(() -> categories.deletePlatform(PLATFORM, child));
        db.update("DELETE FROM product_spu WHERE spu_id=8198001");
        db.update(
                "INSERT INTO product_platform_attr(attr_id,name,values_json)"
                        + " VALUES(8199001,'Fixture',JSON_ARRAY())");
        db.update(
                "INSERT INTO product_platform_attr_category(attr_id,category_id,sort_order)"
                        + " VALUES(8199001,?,0)",
                child);
        status409(() -> categories.deletePlatform(PLATFORM, child));
        db.update("DELETE FROM product_platform_attr_category WHERE attr_id=8199001");
        db.update(
                "INSERT INTO product_brand(brand_id,name,description,logo,first_letter)"
                        + " VALUES(8199002,'Fixture','','/logo','F')");
        db.update(
                "INSERT INTO product_brand_category(brand_id,category_id) VALUES(8199002,?)",
                child);
        status409(() -> categories.deletePlatform(PLATFORM, child));
        db.update("DELETE FROM product_brand_category WHERE brand_id=8199002");
        categories.deletePlatform(PLATFORM, child);
        status404(() -> categories.findPlatform(child));
        categories.deletePlatform(PLATFORM, root);
    }

    @Test
    void auditFailureRollsBackPlatformCreateUpdateDeleteAndStatusWithProductState() {
        String root = create("0", "Root"), leaf = create("0", "Leaf");
        spu(8198001, 801, leaf);
        db.update("DELETE FROM product_catalog_audit WHERE staff_id=8190001");
        for (String action :
                List.of(
                        "PLATFORM_CATEGORY_CREATE",
                        "PLATFORM_CATEGORY_UPDATE",
                        "PLATFORM_CATEGORY_DELETE",
                        "PLATFORM_CATEGORY_STATUS")) {
            db.execute(
                    "ALTER TABLE product_catalog_audit ADD CONSTRAINT"
                            + " reject_platform_category_audit CHECK(action <> '"
                            + action
                            + "')");
            try {
                assertThatThrownBy(
                                () -> {
                                    switch (action) {
                                        case "PLATFORM_CATEGORY_CREATE" -> create("0", "Failed");
                                        case "PLATFORM_CATEGORY_UPDATE" ->
                                                categories.updatePlatform(
                                                        PLATFORM, leaf, input(root, "Changed"));
                                        case "PLATFORM_CATEGORY_DELETE" ->
                                                categories.deletePlatform(PLATFORM, root);
                                        default -> categories.statusPlatform(PLATFORM, leaf, 0);
                                    }
                                })
                        .isInstanceOf(DataAccessException.class);
                assertThat(categories.findPlatform(leaf).name()).isEqualTo("Leaf");
                assertThat(categories.findPlatform(leaf).parentId()).isEqualTo("0");
                assertThat(categories.findPlatform(leaf).status()).isEqualTo(1);
                assertThat(categories.findPlatform(root)).isNotNull();
                assertThat(published(8198001)).isTrue();
                assertThat(
                                db.queryForObject(
                                        "SELECT COUNT(*) FROM product_category WHERE category_id"
                                                + " BETWEEN 8100000 AND 8199999",
                                        Integer.class))
                        .isEqualTo(2);
            } finally {
                db.execute(
                        "ALTER TABLE product_catalog_audit DROP CHECK"
                                + " reject_platform_category_audit");
            }
        }
    }

    @Test
    void sharedHttpRoutesUseExplicitPlatformRealmAndNeverPromoteMerchant() {
        var body = Map.of("name", "Platform HTTP", "image", "/image");
        var created = request(HttpMethod.POST, BASE, body, "platform", "PLATFORM");
        assertThat(created.getStatusCode().value()).isEqualTo(200);
        String id = created.getBody().path("categoryId").textValue();
        assertThat(created.getBody().path("shopId").textValue()).isEqualTo("0");
        verify(platformAccess).require("Bearer platform", "product:category:create", "POST", BASE);
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        BASE + "?categoryId=" + id,
                                        null,
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(200);
        verify(platformAccess).require("Bearer platform", "product:category:read", "GET", BASE);
        assertThat(
                        request(HttpMethod.GET, BASE + "?categoryId=" + id, null, "merchant", null)
                                .getStatusCode()
                                .value())
                .isEqualTo(404);
        verify(access).require("Bearer merchant", "product:category:read", "GET", BASE);
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        BASE + "?categoryId=" + id,
                                        null,
                                        "merchant",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        assertThat(
                        request(HttpMethod.GET, BASE + "?categoryId=" + id, null, "platform", null)
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        BASE + "/platform_categories",
                                        null,
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(200);
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        BASE + "/get_list_by_parent_id?parentId=0",
                                        null,
                                        "platform",
                                        "PLATFORM")
                                .getBody()
                                .path("total")
                                .longValue())
                .isGreaterThanOrEqualTo(1);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        BASE,
                                        Map.of(
                                                "categoryId",
                                                id,
                                                "name",
                                                "Edited",
                                                "image",
                                                "/image"),
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(200);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        BASE + "/category_enable_or_disable",
                                        Map.of("categoryId", id, "status", 0),
                                        "platform",
                                        "PLATFORM")
                                .getBody()
                                .path("status")
                                .intValue())
                .isZero();
        assertThat(
                        request(
                                        HttpMethod.DELETE,
                                        BASE + "?categoryId=" + id,
                                        null,
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(200);
    }
}
