package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.common.ProductPlatformAccess;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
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
            "spring.datasource.url=jdbc:tc:mysql:8.4:///platform_product_catalog_http_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductPlatformCatalogHttpTests {
    private static final String BASE = "/mall4cloud_product/admin/attr";
    private static final ProductPlatformActor PLATFORM = new ProductPlatformActor("9801", "1");
    private static final ProductActor MERCHANT = new ProductActor("9802", "98", "1");
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;
    @MockitoBean ProductAccess merchantAccess;
    @MockitoBean ProductPlatformAccess platformAccess;
    @MockitoBean ProductIds ids;

    @BeforeEach
    void prepare() {
        reset(merchantAccess, platformAccess, ids);
        db.update("DELETE FROM product_platform_attr_category");
        db.update("DELETE FROM product_platform_attr");
        db.update("DELETE FROM product_shop_attr WHERE shop_id=98");
        db.update("DELETE FROM product_catalog_audit WHERE staff_id IN (9801,9802)");
        db.update(
                "DELETE FROM product_brand_category WHERE category_id=98101 OR brand_id IN"
                        + " (98201,98202,98203)");
        db.update("DELETE FROM product_brand WHERE brand_id IN (98201,98202,98203)");
        db.update("DELETE FROM product_category WHERE category_id=98101");
        db.update(
                "INSERT INTO product_category(category_id,shop_id,name,image,level,path)"
                        + " VALUES(98101,0,'Platform','','0',JSON_ARRAY('98101'))");
        var next = new AtomicLong(9007199254741993L);
        doAnswer(call -> Long.toString(next.getAndIncrement())).when(ids).next("attr");
        doReturn(PLATFORM)
                .when(platformAccess)
                .require(eq("Bearer platform"), anyString(), anyString(), anyString());
        doReturn(MERCHANT)
                .when(merchantAccess)
                .require(eq("Bearer merchant"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(platformAccess)
                .require(eq("Bearer merchant"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(merchantAccess)
                .require(eq("Bearer platform"), anyString(), anyString(), anyString());
    }

    private ResponseEntity<JsonNode> request(
            HttpMethod method, String suffix, Object body, String token, String realm) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        if (realm != null) headers.set("X-Actor-Type", realm);
        return http.exchange(
                BASE + suffix, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private String createBasic() {
        var response =
                request(
                        HttpMethod.POST,
                        "",
                        Map.of("name", "Platform color", "categoryIds", List.of("98101")),
                        "platform",
                        "PLATFORM");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("attrId").isTextual()).isTrue();
        return response.getBody().path("attrId").textValue();
    }

    @Test
    void importantBasicAttributeUsesIndependentStrictBooleanMarker() {
        String id = createBasic();
        assertThat(
                        request(HttpMethod.GET, "?attrId=" + id, null, "platform", "PLATFORM")
                                .getBody()
                                .path("required")
                                .booleanValue())
                .isFalse();
        var body = new java.util.HashMap<String, Object>();
        body.put("attrId", id);
        body.put("name", "Important");
        body.put("categoryIds", List.of("98101"));
        body.put("required", true);
        assertThat(request(HttpMethod.PUT, "", body, "platform", "PLATFORM").getStatusCode())
                .isEqualTo(HttpStatus.OK);
        var saved =
                request(HttpMethod.GET, "?attrId=" + id, null, "platform", "PLATFORM").getBody();
        assertThat(saved.path("required").booleanValue()).isTrue();
        assertThat(saved.path("searchType").intValue()).isZero();
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        "/get_attrs_by_category_id?categoryId=98101",
                                        null,
                                        "merchant",
                                        null)
                                .getBody()
                                .get(0)
                                .path("required")
                                .booleanValue())
                .isTrue();
        for (Object bad : List.of("true", 1, List.of(), Map.of())) {
            body.put("required", bad);
            assertThat(request(HttpMethod.PUT, "", body, "platform", "PLATFORM").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        body.put("required", null);
        assertThat(request(HttpMethod.PUT, "", body, "platform", "PLATFORM").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        body.put("required", true);
        body.put("attrType", 0);
        assertThat(request(HttpMethod.PUT, "", body, "platform", "PLATFORM").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(HttpMethod.GET, "?attrId=" + id, null, "platform", "PLATFORM")
                                .getBody()
                                .path("required")
                                .booleanValue())
                .isTrue();
    }

    @Test
    void platformCrudDefaultsAndExactPermissionBindingsNeverCallMerchantAccess() {
        String id = createBasic();
        verify(platformAccess).require("Bearer platform", "product:attr:create", "POST", BASE);
        var get = request(HttpMethod.GET, "?attrId=" + id, null, "platform", "PLATFORM");
        assertThat(get.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get.getBody().path("attrType").intValue()).isEqualTo(1);
        assertThat(get.getBody().path("searchType").intValue()).isZero();
        assertThat(get.getBody().path("values").size()).isZero();
        verify(platformAccess).require("Bearer platform", "product:attr:read", "GET", BASE);
        var page = request(HttpMethod.GET, "/page?name=color", null, "platform", "PLATFORM");
        assertThat(page.getBody().path("total").longValue()).isEqualTo(1);
        assertThat(page.getBody().path("page").intValue()).isEqualTo(1);
        verify(platformAccess)
                .require("Bearer platform", "product:attr:page", "GET", BASE + "/page");
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        "",
                                        Map.of(
                                                "attrId",
                                                id,
                                                "name",
                                                "Search color",
                                                "searchType",
                                                1,
                                                "values",
                                                List.of("Red"),
                                                "categoryIds",
                                                List.of("98101")),
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        verify(platformAccess).require("Bearer platform", "product:attr:update", "PUT", BASE);
        assertThat(
                        request(HttpMethod.GET, "?attrId=" + id, null, "platform", "PLATFORM")
                                .getBody()
                                .path("values")
                                .get(0)
                                .textValue())
                .isEqualTo("Red");
        assertThat(
                        request(HttpMethod.DELETE, "?attrId=" + id, null, "platform", "PLATFORM")
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        verify(platformAccess).require("Bearer platform", "product:attr:delete", "DELETE", BASE);
        assertThat(
                        request(HttpMethod.GET, "?attrId=" + id, null, "platform", "PLATFORM")
                                .getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        verifyNoInteractions(merchantAccess);
    }

    @Test
    void categoryListingBindsEachRealmAndTypeToTheActualRoute() {
        createBasic();
        String suffix = "/get_attrs_by_category_id";
        var platform =
                request(HttpMethod.GET, suffix + "?categoryId=98101", null, "platform", "PLATFORM");
        assertThat(platform.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(platform.getBody().size()).isEqualTo(1);
        verify(platformAccess)
                .require("Bearer platform", "product:attr:category-list", "GET", BASE + suffix);
        var merchant =
                request(
                        HttpMethod.GET,
                        suffix + "?categoryId=98101&attrType=1",
                        null,
                        "merchant",
                        null);
        assertThat(merchant.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(merchant.getBody().size()).isEqualTo(1);
        verify(merchantAccess)
                .require("Bearer merchant", "product:attr:category-list", "GET", BASE + suffix);
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        suffix + "?categoryId=98101&attrType=0",
                                        null,
                                        "merchant",
                                        null)
                                .getBody()
                                .size())
                .isZero();
        for (String query :
                List.of(
                        "?categoryId=98101&attrType=2",
                        "?categoryId=98101&shopId=98",
                        "?categoryId=98101&attrType=1&attrType=0"))
            assertThat(
                            request(HttpMethod.GET, suffix + query, null, "platform", "PLATFORM")
                                    .getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void platformShopListRequiresExplicitShopAndMerchantCannotOverrideTenantOrAttributeType() {
        var body = Map.of("name", "Shop color", "values", List.of("Red"));
        assertThat(request(HttpMethod.POST, "", body, "merchant", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        clearInvocations(merchantAccess, platformAccess);
        assertThat(
                        request(HttpMethod.GET, "/get_shop_attrs", null, "platform", "PLATFORM")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        var listed =
                request(HttpMethod.GET, "/get_shop_attrs?shopId=98", null, "platform", "PLATFORM");
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody().size()).isEqualTo(1);
        verify(platformAccess, times(2))
                .require("Bearer platform", "product:attr:list", "GET", BASE + "/get_shop_attrs");
        verifyNoInteractions(merchantAccess);
        assertThat(
                        request(HttpMethod.GET, "/get_shop_attrs?shopId=97", null, "merchant", null)
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        for (Map<String, Object> invalid :
                List.<Map<String, Object>>of(
                        Map.of("name", "n", "values", List.of("v"), "attrType", 1),
                        Map.of("name", "n", "values", List.of("v"), "shopId", "0")))
            assertThat(request(HttpMethod.POST, "", invalid, "merchant", null).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(request(HttpMethod.GET, "/page", null, "merchant", "PLATFORM").getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(request(HttpMethod.GET, "/page", null, "platform", "MERCHANT").getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void unknownRealmAndMalformedPlatformInputsAreRejectedWithoutWrites() {
        var body = Map.of("name", "n", "categoryIds", List.of("98101"));
        assertThat(request(HttpMethod.POST, "", body, "platform", "ADMIN").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(merchantAccess, platformAccess);
        for (Map<String, Object> invalid :
                List.<Map<String, Object>>of(
                        Map.of("name", "n", "categoryIds", List.of("98101"), "shopId", "0"),
                        Map.of("name", "n", "categoryIds", List.of(98101)),
                        Map.of("name", "n", "categoryIds", List.of("98101"), "attrType", "1"),
                        Map.of(
                                "name",
                                "n",
                                "categoryIds",
                                List.of("98101"),
                                "values",
                                List.of("v", "v"))))
            assertThat(
                            request(HttpMethod.POST, "", invalid, "platform", "PLATFORM")
                                    .getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(HttpMethod.POST, "?shopId=0", body, "platform", "PLATFORM")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_platform_attr", Integer.class))
                .isZero();
    }

    private ResponseEntity<JsonNode> brandRequest(String query, String token, String realm) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        if (realm != null) headers.set("X-Actor-Type", realm);
        return http.exchange(
                "/mall4cloud_product/admin/brand/get_brand_by_category_id" + query,
                HttpMethod.GET,
                new HttpEntity<>(null, headers),
                JsonNode.class);
    }

    @Test
    void sharedBrandCategoryRouteBindsBothRealmsAndOnlyReturnsEnabledAssociatedBrands() {
        String path = "/mall4cloud_product/admin/brand/get_brand_by_category_id";
        for (long id : List.of(98201L, 98202L, 98203L))
            db.update(
                    "INSERT INTO"
                        + " product_brand(brand_id,name,description,logo,first_letter,sort_order,status)"
                        + " VALUES(?,?,'','https://example.test/logo.png','B',0,?)",
                    id,
                    "Brand " + id,
                    id == 98202L ? 0 : 1);
        db.update("INSERT INTO product_brand_category VALUES(98201,0,98101),(98202,0,98101)");
        for (String realm : List.of("PLATFORM", "MERCHANT")) {
            String token = realm.equals("PLATFORM") ? "platform" : "merchant";
            var response = brandRequest("?categoryId=98101", token, realm);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody().size()).isEqualTo(1);
            assertThat(response.getBody().get(0).path("brandId").textValue()).isEqualTo("98201");
        }
        verify(platformAccess)
                .require("Bearer platform", "product:brand:category-list", "GET", path);
        verify(merchantAccess)
                .require("Bearer merchant", "product:brand:category-list", "GET", path);
        for (String query :
                List.of(
                        "?categoryId=98101&shopId=98",
                        "?categoryId=98101&categoryId=98101",
                        "?unknown=98101"))
            assertThat(brandRequest(query, "platform", "PLATFORM").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        clearInvocations(platformAccess, merchantAccess);
        assertThat(brandRequest("?categoryId=98101", "platform", "ADMIN").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(platformAccess, merchantAccess);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(platformAccess)
                .require("Bearer platform", "product:brand:category-list", "GET", path);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(merchantAccess)
                .require("Bearer merchant", "product:brand:category-list", "GET", path);
        assertThat(brandRequest("?categoryId=98101", "platform", "PLATFORM").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(brandRequest("?categoryId=98101", "merchant", "MERCHANT").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
