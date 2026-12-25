package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.category.ProductCategories;
import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.common.ProductPlatformActor;
import com.nwpu.taobay.product.publication.ProductPublication;
import com.nwpu.taobay.product.publication.ProductPublication.*;
import com.nwpu.taobay.product.stock.SkuStockLocks;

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

import java.math.BigDecimal;
import java.util.LinkedHashMap;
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
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_publication_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductPublicationTests {
    private static final String BASE = "/mall4cloud_product/admin/spu";
    private static final ProductActor ACTOR = new ProductActor("9001", "77", "1");
    private static final ProductActor OTHER = new ProductActor("9002", "88", "1");
    private static final ProductPlatformActor PLATFORM = new ProductPlatformActor("9003", "1");
    @Autowired ProductPublication publication;
    @Autowired SkuStockLocks locks;
    @Autowired ProductCategories categories;
    @Autowired JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @MockitoBean ProductIds ids;
    @MockitoBean ProductAccess access;

    @BeforeEach
    void setup() {
        reset(ids, access);
        db.update("DELETE FROM product_sku_stock_lock");
        db.update("DELETE FROM product_spu_attr_reference");
        db.update("DELETE FROM product_sku");
        db.update("DELETE FROM product_spu");
        db.update("DELETE FROM product_brand_category");
        db.update("DELETE FROM product_brand");
        db.update("DELETE FROM product_platform_attr_category");
        db.update("DELETE FROM product_platform_attr");
        db.update("DELETE FROM product_shop_attr");
        db.update("DELETE FROM product_catalog_audit");
        db.update("DELETE FROM product_category WHERE parent_id IS NOT NULL");
        db.update("DELETE FROM product_category");
        db.update(
                "INSERT INTO product_category(category_id,shop_id,name,image,level,path)"
                        + " VALUES(701,0,'Platform root','/p',0,'[\"701\"]'),(711,77,'Shop"
                        + " root','/s',0,'[\"711\"]'),(721,88,'Other shop','/o',0,'[\"721\"]')");
        db.update(
                "INSERT INTO product_category(category_id,shop_id,parent_id,name,image,level,path)"
                        + " VALUES(702,0,701,'Platform"
                        + " leaf','/pl',1,'[\"701\",\"702\"]'),(712,77,711,'Shop"
                        + " leaf','/sl',1,'[\"711\",\"712\"]')");
        db.update(
                "INSERT INTO product_brand(brand_id,name,description,logo,first_letter)"
                        + " VALUES(801,'Brand','','/brand','B'),(802,'Unbound','','/other','U')");
        db.update("INSERT INTO product_brand_category(brand_id,category_id) VALUES(801,702)");
        db.update(
                "INSERT INTO"
                    + " product_platform_attr(attr_id,name,attr_type,values_json,required_flag)"
                    + " VALUES(901,'Material',1,'[\"cotton\"]',TRUE),(902,'Size',0,'[\"S\",\"M\"]',FALSE),(903,'Unbound',1,'[]',FALSE)");
        db.update(
                "INSERT INTO product_platform_attr_category(attr_id,category_id,sort_order)"
                        + " VALUES(901,702,0),(902,702,1)");
        db.update(
                "INSERT INTO product_shop_attr(attr_id,shop_id,name,description,values_json)"
                        + " VALUES(911,77,'Color','','[\"red\",\"blue\"]'),(912,88,'Other"
                        + " color','','[\"red\"]'),(913,77,'Size','','[\"S\"]')");
        var next = new AtomicLong(9007199254740993L);
        doAnswer(c -> Long.toString(next.getAndIncrement())).when(ids).next(anyString());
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

    private Input input(List<Axis> axes, List<SkuInput> skus) {
        return new Input(
                "Product 😀",
                "Selling points",
                "702",
                "712",
                "801",
                32767,
                "/main",
                List.of("/2", "/1"),
                "<p>Details</p>",
                List.of(new Basic("901", "hand-entered material")),
                axes,
                skus);
    }

    private Input input() {
        return input(List.of(), List.of(sku(null, Map.of(), "12.34", null, 2)));
    }

    private SkuInput sku(
            String id, Map<String, String> specs, String price, String market, int stock) {
        return new SkuInput(
                id,
                specs,
                new BigDecimal(price),
                market == null ? null : new BigDecimal(market),
                stock);
    }

    private Input basic(Input source, List<Basic> basic) {
        return new Input(
                source.name(),
                source.sellingPoints(),
                source.platformCategoryId(),
                source.shopCategoryId(),
                source.brandId(),
                source.sortOrder(),
                source.mainImage(),
                source.carouselImages(),
                source.description(),
                basic,
                source.salesAttributes(),
                source.skus());
    }

    private Axis color() {
        return new Axis("911", List.of(new Value("red", "/red"), new Value("blue", null)));
    }

    private Axis size() {
        return new Axis("902", List.of(new Value("S", null), new Value("M", null)));
    }

    private void status(int expected, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(expected));
    }

    private ResponseEntity<JsonNode> request(
            HttpMethod method, String path, Object body, String token) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> body() {
        Map<String, Object> result = json.convertValue(input(), LinkedHashMap.class);
        for (var sku : (List<Map<String, Object>>) result.get("skus")) sku.remove("skuId");
        return result;
    }

    private long count(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    @Test
    void publicationPersistsSnapshotsExactFenLargeIdsAndPublicDetailCompatibility() {
        var axes = List.of(color(), size());
        String id =
                publication.create(
                        ACTOR,
                        input(
                                axes,
                                List.of(
                                        sku(
                                                null,
                                                Map.of("911", "red", "902", "S"),
                                                "12.34",
                                                "19.99",
                                                2),
                                        sku(
                                                null,
                                                Map.of("911", "blue", "902", "M"),
                                                "2.01",
                                                null,
                                                3))));
        assertThat(id).isEqualTo("9007199254740993");
        var result = publication.get(ACTOR, id);
        assertThat(result.published()).isTrue();
        assertThat(result.totalStock()).isEqualTo("5");
        assertThat(result.carouselImages()).containsExactly("/2", "/1");
        assertThat(result.basicAttributes())
                .containsExactly(new BasicSnapshot("901", "Material", "hand-entered material"));
        assertThat(result.salesAttributes())
                .extracting(AxisSnapshot::source)
                .containsExactly("MERCHANT", "PLATFORM");
        assertThat(result.skus()).extracting(Sku::priceFen).containsExactly("1234", "201");
        assertThat(result.skus().get(0).marketPriceFen()).isEqualTo("1999");
        assertThat(result.skus().get(0).price()).isEqualByComparingTo("12.34");
        assertThat(
                        db.queryForMap(
                                "SELECT created_at,updated_at FROM product_spu WHERE spu_id=?", id))
                .allSatisfy((k, v) -> assertThat(v).isNotNull());
        assertThat(count("product_spu_attr_reference")).isEqualTo(3);
        assertThat(count("product_catalog_audit")).isEqualTo(1);
        var publicDetail =
                request(
                        HttpMethod.GET,
                        "/mall4cloud_product/ua/spu/prod_info?spuId=" + id,
                        null,
                        null);
        assertThat(publicDetail.getStatusCode()).isEqualTo(HttpStatus.OK);
        var p = publicDetail.getBody();
        assertThat(p.path("spuId").asText()).isEqualTo(id);
        assertThat(p.at("/images/main").asText()).isEqualTo("/main");
        assertThat(p.at("/images/thumbnails/0").asText()).isEqualTo("/2");
        assertThat(p.at("/skus/0/specs/Color").asText()).isEqualTo("red");
        assertThat(p.at("/skus/0/specs/Size").asText()).isEqualTo("S");
        assertThat(p.at("/skus/0/price").decimalValue()).isEqualByComparingTo("12.34");
        assertThat(p.at("/skus/0/availableStock").asInt()).isEqualTo(2);
        db.update("UPDATE product_platform_attr SET name='Changed' WHERE attr_id=901");
        db.update("UPDATE product_shop_attr SET name='Changed color' WHERE attr_id=911");
        assertThat(publication.get(ACTOR, id).basicAttributes().get(0).name())
                .isEqualTo("Material");
        assertThat(publication.get(ACTOR, id).salesAttributes().get(0).name()).isEqualTo("Color");
    }

    @Test
    void optionalFieldsAndLargeStockTotalsPreserveExactMoney() {
        var value =
                input(
                        List.of(color()),
                        List.of(
                                sku(
                                        null,
                                        Map.of("911", "red"),
                                        "92233720368547758.07",
                                        "0",
                                        Integer.MAX_VALUE),
                                sku(null, Map.of("911", "blue"), "0.01", null, Integer.MAX_VALUE)));
        value =
                new Input(
                        value.name(),
                        value.sellingPoints(),
                        value.platformCategoryId(),
                        value.shopCategoryId(),
                        null,
                        null,
                        value.mainImage(),
                        value.carouselImages(),
                        null,
                        value.basicAttributes(),
                        value.salesAttributes(),
                        value.skus());
        var saved = publication.get(ACTOR, publication.create(ACTOR, value));
        assertThat(saved.brandId()).isNull();
        assertThat(saved.sortOrder()).isNull();
        assertThat(saved.description()).isEmpty();
        assertThat(saved.totalStock()).isEqualTo("4294967294");
        assertThat(saved.skus().get(0).priceFen()).isEqualTo(Long.toString(Long.MAX_VALUE));
        assertThat(saved.skus().get(0).marketPriceFen()).isEqualTo("0");
    }

    @Test
    void rejectsMissingImportantBasicWrongCategoryBrandAndForeignSalesReferences() {
        status(400, () -> publication.create(ACTOR, basic(input(), List.of())));
        status(
                400,
                () -> publication.create(ACTOR, basic(input(), List.of(new Basic("903", "x")))));
        status(
                400,
                () -> publication.create(ACTOR, basic(input(), List.of(new Basic("901", " ")))));
        status(
                400,
                () ->
                        publication.create(
                                ACTOR,
                                basic(
                                        input(),
                                        List.of(new Basic("901", "a"), new Basic("901", "b")))));
        status(
                400,
                () ->
                        publication.create(
                                ACTOR,
                                input(
                                        List.of(new Axis("912", List.of(new Value("red", null)))),
                                        List.of(sku(null, Map.of("912", "red"), "1", null, 1)))));
        var invalidBrand = body();
        invalidBrand.put("brandId", "802");
        assertThat(request(HttpMethod.POST, BASE, invalidBrand, "merchant").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        var foreign = body();
        foreign.put("shopCategoryId", "721");
        assertThat(request(HttpMethod.POST, BASE, foreign, "merchant").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        db.update("UPDATE product_category SET status=0 WHERE category_id=701");
        status(400, () -> publication.create(ACTOR, input()));
        db.update("UPDATE product_category SET status=1 WHERE category_id=701");
        db.update("UPDATE product_category SET status=0 WHERE category_id=711");
        status(400, () -> publication.create(ACTOR, input()));
        db.update("UPDATE product_category SET status=1 WHERE category_id=711");
        db.update("UPDATE product_brand SET status=0 WHERE brand_id=801");
        status(400, () -> publication.create(ACTOR, input()));
        assertThat(count("product_spu")).isZero();
        assertThat(count("product_sku")).isZero();
        assertThat(count("product_catalog_audit")).isZero();
    }

    @Test
    void enforcesAxisLimitsValuesImagesAndUniquePartialCombinations() {
        for (var axes :
                List.of(
                        List.of(color(), size(), new Axis("913", List.of(new Value("S", null)))),
                        List.of(color(), new Axis("902", List.of(new Value("S", "/bad")))),
                        List.of(color(), color()),
                        List.of(new Axis("911", List.of(new Value("green", null)))),
                        List.of(
                                new Axis(
                                        "911",
                                        List.of(new Value("red", null), new Value("red", null)))),
                        List.of(size(), new Axis("913", List.of(new Value("S", null))))))
            status(
                    400,
                    () ->
                            publication.create(
                                    ACTOR,
                                    input(
                                            axes,
                                            List.of(
                                                    sku(
                                                            null,
                                                            Map.of("911", "red"),
                                                            "1",
                                                            null,
                                                            0)))));
        status(
                400,
                () ->
                        publication.create(
                                ACTOR,
                                input(
                                        List.of(color()),
                                        List.of(
                                                sku(null, Map.of("911", "red"), "1", null, 0),
                                                sku(null, Map.of("911", "red"), "2", null, 1)))));
        status(
                400,
                () ->
                        publication.create(
                                ACTOR,
                                input(
                                        List.of(color()),
                                        List.of(
                                                sku(
                                                        null,
                                                        Map.of("911", "red", "902", "S"),
                                                        "1",
                                                        null,
                                                        1)))));
        status(
                400,
                () ->
                        publication.create(
                                ACTOR,
                                input(
                                        List.of(),
                                        List.of(
                                                sku(null, Map.of(), "1", null, 1),
                                                sku(null, Map.of(), "2", null, 1)))));
        String id =
                publication.create(
                        ACTOR,
                        input(
                                List.of(color(), size()),
                                List.of(
                                        sku(
                                                null,
                                                Map.of("911", "red", "902", "S"),
                                                "1",
                                                null,
                                                0))));
        assertThat(publication.get(ACTOR, id).skus()).hasSize(1);
    }

    @Test
    void rejectsInvalidPriceInventoryAndPublicationStructure() {
        for (String price : List.of("0", "-1", "0.001", "92233720368547758.08"))
            status(
                    400,
                    () ->
                            publication.create(
                                    ACTOR,
                                    input(
                                            List.of(),
                                            List.of(sku(null, Map.of(), price, null, 0)))));
        status(
                400,
                () ->
                        publication.create(
                                ACTOR,
                                input(List.of(), List.of(sku(null, Map.of(), "1", "-0.01", 0)))));
        status(
                400,
                () ->
                        publication.create(
                                ACTOR,
                                input(List.of(), List.of(sku(null, Map.of(), "1", null, -1)))));
        for (String field : List.of("name", "sellingPoints", "mainImage")) {
            var b = body();
            b.put(field, " ");
            assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (Object images :
                List.of(List.of(), java.util.Collections.nCopies(10, "/image"), List.of(" "))) {
            var b = body();
            b.put("carouselImages", images);
            assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (int sort : List.of(-1, 32768)) {
            var b = body();
            b.put("sortOrder", sort);
            assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(count("product_spu")).isZero();
    }

    @Test
    void fullEditRetainsReservedUnitsAndCannotRemoveAnActiveSku() {
        String spu = publication.create(ACTOR, input(List.of(color()), List.of(
                sku(null, Map.of("911", "red"), "1", null, 5),
                sku(null, Map.of("911", "blue"), "2", null, 2))));
        var before = publication.get(ACTOR, spu);
        String red = before.skus().get(0).skuId(), blue = before.skus().get(1).skuId();
        locks.reserve("ORD1", "55", List.of(new SkuStockLocks.Item(spu, red, 3)));
        var keepBlue = sku(blue, Map.of("911", "blue"), "2", null, 2);
        var onlyBlue = input(List.of(color()), List.of(keepBlue));
        status(409, () -> publication.update(ACTOR, spu, onlyBlue));
        assertThat(publication.get(ACTOR, spu)).isEqualTo(before);
        publication.update(ACTOR, spu, input(List.of(color()), List.of(
                sku(red, Map.of("911", "red"), "3", null, 6), keepBlue)));
        assertThat(db.queryForMap("SELECT available_stock,locked_stock FROM product_sku WHERE sku_id=?", red))
                .containsEntry("available_stock", 3).containsEntry("locked_stock", 3);
        locks.confirm("ORD1");
        assertThat(publication.get(ACTOR, spu).totalStock()).isEqualTo("5");
        publication.update(ACTOR, spu, onlyBlue);
        assertThat(publication.get(ACTOR, spu).skus()).hasSize(1);
    }

    @Test
    void updatePreservesSkuIdentityAndNeverAllowsInventoryDecreaseByReplacingId() {
        String id =
                publication.create(
                        ACTOR,
                        input(
                                List.of(color()),
                                List.of(
                                        sku(null, Map.of("911", "red"), "1", null, 5),
                                        sku(null, Map.of("911", "blue"), "2", null, 2))));
        var before = publication.get(ACTOR, id);
        String red = before.skus().get(0).skuId(), blue = before.skus().get(1).skuId();
        status(
                400,
                () ->
                        publication.update(
                                ACTOR,
                                id,
                                input(
                                        List.of(color()),
                                        List.of(sku(red, Map.of("911", "red"), "2", null, 4)))));
        status(
                400,
                () ->
                        publication.update(
                                ACTOR,
                                id,
                                input(
                                        List.of(color()),
                                        List.of(sku(null, Map.of("911", "red"), "2", null, 4)))));
        status(
                400,
                () ->
                        publication.update(
                                ACTOR,
                                id,
                                input(
                                        List.of(color()),
                                        List.of(sku(red, Map.of("911", "blue"), "2", null, 5)))));
        status(
                404,
                () ->
                        publication.update(
                                ACTOR,
                                id,
                                input(
                                        List.of(color()),
                                        List.of(sku("999", Map.of("911", "red"), "2", null, 6)))));
        // Retained SKU must be updated in place, so an order-like FK does not prevent editing it.
        db.execute(
                "CREATE TABLE publication_test_order(sku_id BIGINT PRIMARY KEY,FOREIGN KEY(sku_id)"
                        + " REFERENCES product_sku(sku_id))");
        try {
            db.update("INSERT INTO publication_test_order VALUES(?)", red);
            publication.update(
                    ACTOR,
                    id,
                    input(
                            List.of(color()),
                            List.of(sku(red, Map.of("911", "red"), "3.25", "4.01", 6))));
            var after = publication.get(ACTOR, id);
            assertThat(after.skus()).hasSize(1);
            assertThat(after.skus().get(0).skuId()).isEqualTo(red);
            assertThat(after.skus().get(0).stock()).isEqualTo(6);
            assertThat(after.skus().get(0).priceFen()).isEqualTo("325");
            assertThat(after.totalStock()).isEqualTo("6");
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM product_sku WHERE sku_id=?",
                                    Integer.class,
                                    blue))
                    .isZero();
            status(
                    409,
                    () ->
                            publication.update(
                                    ACTOR,
                                    id,
                                    input(
                                            List.of(size()),
                                            List.of(sku(null, Map.of("902", "S"), "1", null, 0)))));
            assertThat(publication.get(ACTOR, id).skus().get(0).skuId()).isEqualTo(red);
        } finally {
            db.execute("DROP TABLE publication_test_order");
        }
        publication.update(
                ACTOR,
                id,
                input(List.of(size()), List.of(sku(null, Map.of("902", "S"), "1", null, 0))));
        assertThat(publication.get(ACTOR, id).skus().get(0).skuId()).isNotEqualTo(red);
        assertThat(publication.get(ACTOR, id).salesAttributes().get(0).attrId()).isEqualTo("902");
        assertThat(count("product_spu_attr_reference")).isEqualTo(2);
    }

    @Test
    void downedProductCanEditDisabledCatalogWithoutRepublishing() {
        String id = publication.create(ACTOR, input());
        String skuId = publication.get(ACTOR, id).skus().get(0).skuId();
        categories.status(ACTOR, "711", 0);
        db.update("UPDATE product_brand SET status=0 WHERE brand_id=801");
        publication.update(
                ACTOR, id, input(List.of(), List.of(sku(skuId, Map.of(), "1", null, 3))));
        assertThat(publication.get(ACTOR, id).published()).isFalse();
        assertThat(publication.get(ACTOR, id).totalStock()).isEqualTo("3");
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        "/mall4cloud_product/ua/spu/prod_info?spuId=" + id,
                                        null,
                                        null)
                                .getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        categories.status(ACTOR, "711", 1);
        assertThat(publication.get(ACTOR, id).published()).isFalse();
    }

    @Test
    void auditFailureRollsBackProductSkuReferencesAndStock() {
        String id = publication.create(ACTOR, input());
        var before = publication.get(ACTOR, id);
        db.update("DELETE FROM product_catalog_audit");
        for (String action : List.of("SPU_CREATE", "SPU_UPDATE")) {
            db.execute(
                    "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_publication_audit"
                            + " CHECK(action <> '"
                            + action
                            + "')");
            try {
                assertThatThrownBy(
                                () -> {
                                    if (action.equals("SPU_CREATE"))
                                        publication.create(ACTOR, input());
                                    else
                                        publication.update(
                                                ACTOR,
                                                id,
                                                input(
                                                        List.of(size()),
                                                        List.of(
                                                                sku(
                                                                        null,
                                                                        Map.of("902", "S"),
                                                                        "7",
                                                                        null,
                                                                        11))));
                                })
                        .isInstanceOf(DataAccessException.class);
                assertThat(count("product_spu")).isEqualTo(1);
                assertThat(count("product_sku")).isEqualTo(1);
                assertThat(count("product_spu_attr_reference")).isEqualTo(1);
                assertThat(count("product_catalog_audit")).isZero();
                assertThat(publication.get(ACTOR, id)).isEqualTo(before);
            } finally {
                db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_publication_audit");
            }
        }
    }

    @Test
    void httpChecksExactPermissionsOwnershipAndCanonicalQueries() {
        for (String token : java.util.Arrays.asList(null, "member", "platform", "forbidden"))
            assertThat(request(HttpMethod.POST, BASE, body(), token).getStatusCode().value())
                    .isEqualTo("forbidden".equals(token) ? 403 : 401);
        var created = request(HttpMethod.POST, BASE, body(), "merchant");
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        String id = created.getBody().path("spuId").textValue();
        assertThat(id).isEqualTo("9007199254740993");
        verify(access).require("Bearer merchant", "product:spu:create", "POST", BASE);
        assertThat(request(HttpMethod.GET, BASE + "?spuId=" + id, null, "merchant").getStatusCode())
                .isEqualTo(HttpStatus.OK);
        verify(access).require("Bearer merchant", "product:spu:read", "GET", BASE);
        assertThat(request(HttpMethod.GET, BASE + "?spuId=" + id, null, "other").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        var edit = body();
        edit.put("spuId", id);
        edit.put(
                "skus",
                List.of(
                        Map.of(
                                "skuId",
                                publication.get(ACTOR, id).skus().get(0).skuId(),
                                "specs",
                                Map.of(),
                                "price",
                                2.99,
                                "stock",
                                3)));
        assertThat(request(HttpMethod.PUT, BASE, edit, "other").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(request(HttpMethod.PUT, BASE, edit, "merchant").getStatusCode())
                .isEqualTo(HttpStatus.OK);
        verify(access).require("Bearer merchant", "product:spu:update", "PUT", BASE);
        for (String query :
                List.of(
                        "",
                        "?spuId=01",
                        "?spuId=9223372036854775808",
                        "?spuId=" + id + "&spuId=" + id,
                        "?spuId=" + id + "&shopId=77"))
            assertThat(request(HttpMethod.GET, BASE + query, null, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(HttpMethod.POST, BASE + "?shopId=77", body(), "merchant")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void httpRejectsUnknownFieldsCoercionsAndDuplicateKeysWithoutWrites() throws Exception {
        for (String field :
                List.of(
                        "shopId",
                        "staffId",
                        "spuId",
                        "published",
                        "priceFen",
                        "minimumPrice",
                        "totalStock",
                        "extra")) {
            var b = body();
            b.put(field, "1");
            assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (String field :
                List.of(
                        "name",
                        "sellingPoints",
                        "platformCategoryId",
                        "shopCategoryId",
                        "mainImage",
                        "description",
                        "brandId")) {
            var b = body();
            b.put(field, 1);
            assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (Object sort : List.of("1", 1.5, Long.MAX_VALUE, true)) {
            var b = body();
            b.put("sortOrder", sort);
            assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (String field :
                List.of("carouselImages", "basicAttributes", "salesAttributes", "skus")) {
            var b = body();
            b.put(field, Map.of());
            assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (var invalid :
                List.of(
                        Map.of("specs", Map.of(), "price", "1.00", "stock", 1),
                        Map.of("specs", Map.of(), "price", 1, "stock", 1.5),
                        Map.of("specs", Map.of(), "price", 1, "stock", 2147483648L),
                        Map.of("specs", Map.of(), "price", 1, "stock", 1, "skuId", "1"),
                        Map.of("specs", Map.of(), "price", 1, "stock", 1, "unknown", 1))) {
            var b = body();
            b.put("skus", List.of(invalid));
            assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        var b = body();
        b.put("basicAttributes", List.of(Map.of("attrId", "901", "value", "x", "unknown", true)));
        assertThat(request(HttpMethod.POST, BASE, b, "merchant").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        String raw = json.writeValueAsString(body());
        assertThat(
                        request(
                                        HttpMethod.POST,
                                        BASE,
                                        raw.substring(0, raw.length() - 1)
                                                + ",\"name\":\"duplicate\"}",
                                        "merchant")
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(request(HttpMethod.POST, BASE, raw + " {}", "merchant").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(count("product_spu")).isZero();
    }

    @Test
    void httpDecimalParsingNeverRoundsExtraPrecisionIntoValidCents() {
        var body = body();
        body.put(
                "skus",
                List.of(
                        Map.of(
                                "specs",
                                Map.of(),
                                "price",
                                new BigDecimal("0.010000000000000000000000000001"),
                                "stock",
                                1)));
        assertThat(request(HttpMethod.POST, BASE, body, "merchant").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        body.put(
                "skus",
                List.of(
                        Map.of(
                                "specs",
                                Map.of(),
                                "price",
                                new BigDecimal("92233720368547758.07"),
                                "stock",
                                1)));
        var response = request(HttpMethod.POST, BASE, body, "merchant");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(
                        publication
                                .get(ACTOR, response.getBody().path("spuId").asText())
                                .skus()
                                .get(0)
                                .priceFen())
                .isEqualTo("9223372036854775807");
    }

    @Test
    void legacyManagementRejectsMissingMetadataWithoutLosingPublicSpecifications() {
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,shop_id,name,description,detail_images,thumbnails,published)"
                    + " VALUES(31,77,'Legacy','Legacy details','[]','[]',TRUE)");
        db.update(
                "INSERT INTO product_sku(sku_id,spu_id,specs,price,available_stock)"
                        + " VALUES(32,31,'{\"Legacy color\":\"red\"}',1.25,5)");
        status(409, () -> publication.get(ACTOR, "31"));
        status(409, () -> publication.update(ACTOR, "31", input()));
        assertThat(request(HttpMethod.GET, BASE + "?spuId=31", null, "merchant").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        "/mall4cloud_product/ua/spu/prod_info?spuId=31",
                                        null,
                                        null)
                                .getBody()
                                .at("/skus/0/specs/Legacy color")
                                .asText())
                .isEqualTo("red");
        db.update("UPDATE product_spu SET basic_attributes='[]' WHERE spu_id=31");
        status(409, () -> publication.get(ACTOR, "31"));
        db.update(
                "UPDATE product_spu SET basic_attributes=NULL,sales_attributes='[]' WHERE"
                        + " spu_id=31");
        status(409, () -> publication.get(ACTOR, "31"));
        assertThat(
                        db.queryForObject(
                                "SELECT JSON_UNQUOTE(JSON_EXTRACT(specs,'$.\"Legacy color\"')) FROM"
                                        + " product_sku WHERE sku_id=32",
                                String.class))
                .isEqualTo("red");
        assertThat(count("product_catalog_audit")).isZero();
    }

    @Test
    void changingAttributeSourceRequiresANewSkuEvenWhenIdsAndValuesMatch() {
        String id =
                publication.create(
                        ACTOR,
                        input(
                                List.of(size()),
                                List.of(sku(null, Map.of("902", "S"), "1", null, 5))));
        String old = publication.get(ACTOR, id).skus().get(0).skuId();
        db.update(
                "INSERT INTO product_category(category_id,shop_id,name,image,level,path)"
                        + " VALUES(703,0,'Other platform','/p',0,'[\"703\"]')");
        db.update(
                "INSERT INTO product_shop_attr(attr_id,shop_id,name,description,values_json)"
                        + " VALUES(902,77,'Merchant size','','[\"S\",\"M\"]')");
        var original = input();
        var edit =
                new Input(
                        original.name(),
                        original.sellingPoints(),
                        "703",
                        "712",
                        null,
                        null,
                        original.mainImage(),
                        original.carouselImages(),
                        original.description(),
                        List.of(),
                        List.of(size()),
                        List.of(sku(old, Map.of("902", "S"), "1", null, 5)));
        status(400, () -> publication.update(ACTOR, id, edit));
        assertThat(publication.get(ACTOR, id).salesAttributes().get(0).source())
                .isEqualTo("PLATFORM");
        var replacement =
                new Input(
                        edit.name(),
                        edit.sellingPoints(),
                        edit.platformCategoryId(),
                        edit.shopCategoryId(),
                        null,
                        null,
                        edit.mainImage(),
                        edit.carouselImages(),
                        edit.description(),
                        edit.basicAttributes(),
                        edit.salesAttributes(),
                        List.of(sku(null, Map.of("902", "S"), "1", null, 1)));
        publication.update(ACTOR, id, replacement);
        var result = publication.get(ACTOR, id);
        assertThat(result.salesAttributes().get(0).source()).isEqualTo("MERCHANT");
        assertThat(result.skus().get(0).skuId()).isNotEqualTo(old);
    }

    @Test
    void allocatedIdCannotOverwriteAnOmittedSku() {
        String id = publication.create(ACTOR, input());
        var before = publication.get(ACTOR, id);
        doReturn(before.skus().get(0).skuId()).when(ids).next("sku");
        status(
                503,
                () ->
                        publication.update(
                                ACTOR,
                                id,
                                input(
                                        List.of(size()),
                                        List.of(sku(null, Map.of("902", "S"), "1", null, 0)))));
        assertThat(publication.get(ACTOR, id)).isEqualTo(before);
        assertThat(count("product_catalog_audit")).isEqualTo(1);
    }

    @Test
    void mismatchedLegacySpecificationSnapshotsCannotBeReadOrOverwritten() {
        String id =
                publication.create(
                        ACTOR,
                        input(
                                List.of(size()),
                                List.of(sku(null, Map.of("902", "S"), "1", null, 5))));
        for (String specs :
                List.of(
                        "{}",
                        "{\"Old size\":\"S\"}",
                        "{\"Size\":\"S\",\"Other\":\"x\"}",
                        "{\"Size\":\"unknown\"}")) {
            db.update("UPDATE product_sku SET specs=? WHERE spu_id=?", specs, id);
            status(409, () -> publication.get(ACTOR, id));
            status(409, () -> publication.update(ACTOR, id, input()));
            assertThat(count("product_catalog_audit")).isEqualTo(1);
        }
        db.update("UPDATE product_spu SET sales_attributes='[]' WHERE spu_id=?", id);
        db.update("UPDATE product_sku SET specs='{\"Size\":\"S\"}' WHERE spu_id=?", id);
        status(409, () -> publication.get(ACTOR, id));
    }

    @Test
    void ownershipAndMigrationErrorsPrecedeLeafAvailabilityWithoutAllocatingIds() {
        String id = publication.create(ACTOR, input());
        clearInvocations(ids);
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(ids)
                .next(anyString());
        status(404, () -> publication.update(OTHER, id, input()));
        status(404, () -> publication.update(ACTOR, "999", input()));
        db.update("UPDATE product_spu SET sales_attributes=NULL WHERE spu_id=?", id);
        status(409, () -> publication.update(ACTOR, id, input()));
        verifyNoInteractions(ids);
    }

    @Test
    void categoryDisableAndPublicationSerializeForBothCatalogDomains() throws Exception {
        for (boolean platform : List.of(true, false)) {
            db.update("DELETE FROM product_spu_attr_reference");
            db.update("DELETE FROM product_sku");
            db.update("DELETE FROM product_spu");
            db.update("UPDATE product_category SET status=1");
            var start = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            try {
                var create =
                        pool.submit(
                                () -> {
                                    start.await();
                                    try {
                                        return publication.create(ACTOR, input());
                                    } catch (ResponseStatusException e) {
                                        assertThat(e.getStatusCode())
                                                .isEqualTo(HttpStatus.BAD_REQUEST);
                                        return null;
                                    }
                                });
                var disable =
                        pool.submit(
                                () -> {
                                    start.await();
                                    if (platform) categories.statusPlatform(PLATFORM, "701", 0);
                                    else categories.status(ACTOR, "711", 0);
                                    return null;
                                });
                start.countDown();
                String id = create.get(15, TimeUnit.SECONDS);
                disable.get(15, TimeUnit.SECONDS);
                assertThat(
                                db.queryForObject(
                                        "SELECT COUNT(*) FROM product_spu WHERE published=TRUE",
                                        Integer.class))
                        .isZero();
                if (id != null) assertThat(publication.get(ACTOR, id).published()).isFalse();
            } finally {
                pool.shutdownNow();
            }
        }
    }
}
