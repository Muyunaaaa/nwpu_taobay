package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.attribute.PlatformProductAttributes;
import com.nwpu.taobay.product.attribute.ProductAttributes;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@ActiveProfiles("product-db")
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///platform_product_attributes_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class PlatformProductAttributeTests {
    private static final ProductPlatformActor ACTOR = new ProductPlatformActor("9701", "1");
    @Autowired PlatformProductAttributes attributes;
    @Autowired ProductAttributes shopAttributes;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @MockitoBean ProductIds ids;

    @BeforeEach
    void prepare() {
        db.update("DELETE FROM product_platform_attr_category");
        db.update("DELETE FROM product_platform_attr");
        db.update("DELETE FROM product_shop_attr WHERE shop_id=97");
        db.update("DELETE FROM product_catalog_audit WHERE staff_id=9701");
        db.update("DELETE FROM product_category WHERE category_id IN (97101,97102,97103)");
        for (String category : List.of("97101", "97102", "97103"))
            db.update(
                    "INSERT INTO product_category(category_id,shop_id,name,image,level,path)"
                            + " VALUES(?,?,?,'',0,JSON_ARRAY(?))",
                    category,
                    category.equals("97103") ? "97" : "0",
                    "Category " + category,
                    category);
        var next = new AtomicLong(9007199254740993L);
        doAnswer(call -> Long.toString(next.getAndIncrement())).when(ids).next("attr");
    }

    private static PlatformProductAttributes.Input input(
            int type, int search, List<String> values, List<String> categories) {
        return new PlatformProductAttributes.Input("Color", "", type, search, values, categories);
    }

    private static void bad(Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void persistsBasicRulesUnicodeCategoryOrderAndAuditUsingStringIds() throws Exception {
        String id =
                attributes.create(
                        ACTOR,
                        new PlatformProductAttributes.Input(
                                "😀".repeat(20),
                                "😀".repeat(30),
                                1,
                                1,
                                List.of("红", "蓝"),
                                List.of("97102", "97101", "97102")));
        var stored = attributes.get(id);
        assertThat(id).isEqualTo("9007199254740993");
        assertThat(stored.shopId()).isEqualTo("0");
        assertThat(stored.categoryIds()).containsExactly("97102", "97101");
        assertThat(stored.values()).containsExactly("红", "蓝");
        assertThat(stored.createdAt()).isNotNull();
        assertThat(stored.updatedAt()).isNotNull();
        var audit =
                json.readTree(
                        db.queryForObject(
                                "SELECT detail FROM product_catalog_audit"
                                        + " WHERE staff_id=9701 AND action='PLATFORM_ATTR_CREATE'",
                                String.class));
        assertThat(audit.path("categoryIds").size()).isEqualTo(2);
        assertThat(
                        db.queryForObject(
                                "SELECT shop_id FROM product_catalog_audit WHERE staff_id=9701",
                                String.class))
                .isEqualTo("0");
        assertThat(attributes.byCategory("97101", 1)).hasSize(1);
        assertThat(attributes.byCategory("97101", 0)).isEmpty();
        assertThat(attributes.page("😀", 1, 10).total()).isEqualTo(1);
        attributes.update(ACTOR, id, input(1, 0, List.of(), List.of("97101")));
        assertThat(attributes.get(id).values()).isEmpty();
        assertThat(attributes.get(id).categoryIds()).containsExactly("97101");
        attributes.delete(ACTOR, id);
        assertThat(attributes.page(null, 1, 10).records()).isEmpty();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_platform_attr_category",
                                Integer.class))
                .isZero();
    }

    @Test
    void allowsEmptyNonSearchAndSalesValuesAndDoesNotInventNameUniqueness() {
        attributes.create(ACTOR, input(1, 0, null, List.of("97101")));
        String sale = attributes.create(ACTOR, input(0, 0, List.of(), List.of()));
        shopAttributes.create(
                new ProductActor("9701", "97", "1"),
                new ProductAttributes.Input("Color", "", List.of("Red")));
        assertThat(attributes.get(sale).values()).isEmpty();
        assertThat(attributes.get(sale).categoryIds()).isEmpty();
        assertThat(attributes.page("Color", 1, 10).total()).isEqualTo(2);
        assertThat(shopAttributes.shopAttributes(new ProductActor("9701", "97", "1"))).hasSize(1);
    }

    @Test
    void rejectsConditionalRequirementsInvalidTypesAndDuplicatesWithoutMutatingExistingRecord() {
        String id = attributes.create(ACTOR, input(1, 1, List.of("Red"), List.of("97101")));
        for (var invalid :
                List.of(
                        input(1, 0, List.of(), List.of()),
                        input(1, 1, List.of(), List.of("97101")),
                        input(2, 0, List.of(), List.of()),
                        input(1, 2, List.of("v"), List.of("97101")),
                        input(0, 1, List.of(), List.of()),
                        input(1, 1, List.of("Red", "Red"), List.of("97101")),
                        input(1, 1, List.of(" "), List.of("97101")),
                        new PlatformProductAttributes.Input(
                                "😀".repeat(21), "", 1, 0, List.of(), List.of("97101")),
                        new PlatformProductAttributes.Input(
                                "name", "😀".repeat(31), 1, 0, List.of(), List.of("97101")),
                        input(1, 1, List.of("😀".repeat(21)), List.of("97101"))))
            bad(() -> attributes.update(ACTOR, id, invalid));
        assertThat(attributes.get(id).values()).containsExactly("Red");
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_catalog_audit WHERE staff_id=9701",
                                Integer.class))
                .isEqualTo(1);
    }

    @Test
    void refusesMerchantOrMissingCategoriesAndDatabaseForeignKeysPreventDanglingAssociations() {
        for (String category : List.of("97103", "97999")) {
            assertThatThrownBy(
                            () ->
                                    attributes.create(
                                            ACTOR, input(1, 0, List.of(), List.of(category))))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
            assertThatThrownBy(() -> attributes.byCategory(category, 1))
                    .isInstanceOf(ResponseStatusException.class);
        }
        String id = attributes.create(ACTOR, input(1, 0, List.of(), List.of("97101")));
        assertThatThrownBy(() -> db.update("DELETE FROM product_category WHERE category_id=97101"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "INSERT INTO product_platform_attr_category"
                                                + " VALUES(?,0,97103,1)",
                                        id))
                .isInstanceOf(DataAccessException.class);
        assertThat(attributes.get(id).categoryIds()).containsExactly("97101");
    }

    @Test
    void auditFailureRollsBackEveryWriteIncludingCategoryReplacement() {
        rejectAudit("PLATFORM_ATTR_CREATE");
        try {
            assertThatThrownBy(
                            () ->
                                    attributes.create(
                                            ACTOR, input(1, 0, List.of(), List.of("97101"))))
                    .isInstanceOf(DataAccessException.class);
            assertThat(attributes.page(null, 1, 10).total()).isZero();
        } finally {
            allowAudit();
        }
        String id = attributes.create(ACTOR, input(1, 0, List.of(), List.of("97101")));
        rejectAudit("PLATFORM_ATTR_UPDATE");
        try {
            assertThatThrownBy(
                            () ->
                                    attributes.update(
                                            ACTOR,
                                            id,
                                            input(1, 1, List.of("Blue"), List.of("97102"))))
                    .isInstanceOf(DataAccessException.class);
            assertThat(attributes.get(id).categoryIds()).containsExactly("97101");
            assertThat(attributes.get(id).searchType()).isZero();
        } finally {
            allowAudit();
        }
        rejectAudit("PLATFORM_ATTR_DELETE");
        try {
            assertThatThrownBy(() -> attributes.delete(ACTOR, id))
                    .isInstanceOf(DataAccessException.class);
            assertThat(attributes.get(id).categoryIds()).containsExactly("97101");
        } finally {
            allowAudit();
        }
    }

    private void rejectAudit(String action) {
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_platform_attr_audit"
                        + " CHECK(staff_id <> 9701 OR action <> '"
                        + action
                        + "')");
    }

    private void allowAudit() {
        db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_platform_attr_audit");
    }

    @Test
    void literalNamePaginationAndDatabaseValueConstraintsAreEnforced() {
        attributes.create(
                ACTOR,
                new PlatformProductAttributes.Input(
                        "100% cotton", null, 0, 0, List.of(), List.of()));
        attributes.create(ACTOR, input(0, 0, List.of(), List.of()));
        assertThat(attributes.page("%", 1, 10).total()).isEqualTo(1);
        assertThat(attributes.page(null, Integer.MAX_VALUE, 100).records()).isEmpty();
        bad(() -> attributes.page(null, 0, 10));
        bad(() -> attributes.page(null, 1, 101));
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "INSERT INTO"
                                            + " product_platform_attr(attr_id,name,attr_type,search_type,values_json)"
                                            + " VALUES(1,'Invalid',1,1,'[]')"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "INSERT INTO"
                                                + " product_platform_attr(attr_id,name,values_json)"
                                                + " VALUES(1,'Invalid','[123]')"))
                .isInstanceOf(DataAccessException.class);
    }
}
