package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.cart.MemberShoppingCart;
import com.nwpu.taobay.product.category.ProductCategories;
import com.nwpu.taobay.product.common.*;
import com.nwpu.taobay.product.publication.ProductLifecycle;
import com.nwpu.taobay.product.publication.ProductPublication;
import com.nwpu.taobay.product.publication.ProductPublication.*;
import com.nwpu.taobay.product.publication.ProductQuickEdit;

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
import java.util.concurrent.atomic.AtomicLong;

@ActiveProfiles("product-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_lifecycle_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductLifecycleTests {
    private static final String STATUS = "/mall4cloud_product/m/spu/prod_status";
    private static final String APPLY = "/mall4cloud_product/m/spu/relisting_application";
    private static final String REVIEW = "/mall4cloud_product/platform/spu/relisting_review";
    private static final ProductActor ACTOR = new ProductActor("9001", "77", "1");
    private static final ProductActor OTHER = new ProductActor("9002", "88", "1");
    private static final ProductPlatformActor PLATFORM = new ProductPlatformActor("9003", "1");
    @Autowired ProductLifecycle lifecycle;
    @Autowired ProductPublication publication;
    @Autowired ProductQuickEdit quick;
    @Autowired ProductCategories categories;
    @Autowired MemberShoppingCart cart;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired TestRestTemplate http;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean ProductIds ids;
    @MockitoBean ProductAccess access;
    @MockitoBean ProductPlatformAccess platformAccess;
    private String spu;
    private String sku;

    @BeforeEach
    void setup() {
        reset(ids, access, platformAccess);
        db.update("DELETE FROM product_member_cart_request");
        db.update("DELETE FROM product_member_cart_item");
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
        doReturn(PLATFORM)
                .when(platformAccess)
                .require(eq("Bearer platform"), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(platformAccess)
                .require(isNull(), anyString(), anyString(), anyString());
        for (String token : List.of("member", "merchant"))
            doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                    .when(platformAccess)
                    .require(eq("Bearer " + token), anyString(), anyString(), anyString());
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
                .when(platformAccess)
                .require(eq("Bearer forbidden"), anyString(), anyString(), anyString());
        spu = publication.create(ACTOR, input(null));
        sku = publication.get(ACTOR, spu).skus().get(0).skuId();
        clearInvocations(ids);
        db.update("DELETE FROM product_catalog_audit");
    }

    private Input input(String retainedSku) {
        return new Input(
                "Product",
                "Selling points",
                "702",
                "712",
                "801",
                7,
                "/main",
                List.of("/detail"),
                "<p>Description</p>",
                List.of(new Basic("901", "cotton")),
                List.of(),
                List.of(new SkuInput(retainedSku, Map.of(), new BigDecimal("12.34"), null, 5)));
    }

    private Map<String, Object> product() {
        return db.queryForMap("SELECT * FROM product_spu WHERE spu_id=?", spu);
    }

    private long audits() {
        return db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Long.class);
    }

    private void status(int code, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(code));
    }

    private ResponseEntity<JsonNode> request(
            HttpMethod method,
            String path,
            Object body,
            String token,
            String realm,
            MediaType media) {
        var headers = new HttpHeaders();
        if (media != null) headers.setContentType(media);
        if (token != null) headers.setBearerAuth(token);
        if (realm != null) headers.set("X-Actor-Type", realm);
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> request(
            HttpMethod method, String path, Object body, String token, String realm) {
        return request(method, path, body, token, realm, MediaType.APPLICATION_JSON);
    }

    private Map<String, Object> statusBody(String state) {
        return Map.of("spuId", spu, "status", state);
    }

    private Map<String, Object> applicationBody(String revision, String text) {
        return Map.of("spuId", spu, "contentRevision", revision, "applicationText", text);
    }

    private Map<String, Object> reviewBody(String number, String decision, String note) {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("spuId", spu);
        body.put("applicationNo", number);
        body.put("decision", decision);
        if (note != null) body.put("note", note);
        return body;
    }

    private void block() {
        lifecycle.statusPlatform(PLATFORM, spu, "VIOLATION", "Original violation");
    }

    private ProductLifecycle.Detail apply(String text) {
        return lifecycle.apply(ACTOR, spu, lifecycle.get(ACTOR, spu).contentRevision(), text);
    }

    private void quickEdit() {
        quick.update(ACTOR, spu, new ProductQuickEdit.Input("Product", null, null));
    }

    private void assertNoAllocation() {
        verifyNoInteractions(ids);
    }

    @Test
    void ordinaryUpDownPreservesRevisionAndNoopDoesNotAudit() {
        var initial = lifecycle.get(ACTOR, spu);
        assertThat(initial.status()).isEqualTo("PUBLISHED");
        assertThat(initial.contentRevision()).isEqualTo("1");
        assertThat(initial.applicationNo()).isEqualTo("0");
        lifecycle.status(ACTOR, spu, "PUBLISHED", null);
        assertThat(audits()).isZero();
        lifecycle.status(ACTOR, spu, "UNPUBLISHED", null);
        assertThat(lifecycle.get(ACTOR, spu).status()).isEqualTo("UNPUBLISHED");
        assertThat(audits()).isEqualTo(1);
        lifecycle.statusPlatform(PLATFORM, spu, "UNPUBLISHED", null);
        assertThat(audits()).isEqualTo(1);
        lifecycle.statusPlatform(PLATFORM, spu, "PUBLISHED", null);
        assertThat(lifecycle.get(ACTOR, spu).published()).isTrue();
        assertThat(audits()).isEqualTo(2);
        assertThat(lifecycle.get(ACTOR, spu).contentRevision()).isEqualTo("1");
        assertNoAllocation();
    }

    @Test
    void platformViolationIsPrivateRetainsReasonOnUnpublishAndBlocksAllDirectPublishing() {
        status(403, () -> lifecycle.status(ACTOR, spu, "VIOLATION", "Forbidden"));
        block();
        var blocked = lifecycle.get(ACTOR, spu);
        assertThat(blocked.status()).isEqualTo("VIOLATION");
        assertThat(blocked.violationReason()).isEqualTo("Original violation");
        assertThat(blocked.published()).isFalse();
        block();
        lifecycle.status(ACTOR, spu, "UNPUBLISHED", null);
        assertThat(audits()).isEqualTo(1);
        status(409, () -> lifecycle.status(ACTOR, spu, "PUBLISHED", null));
        status(409, () -> lifecycle.statusPlatform(PLATFORM, spu, "PUBLISHED", null));
        assertThat(
                        http.getForEntity(
                                        "/mall4cloud_product/ua/spu/prod_info?spuId=" + spu,
                                        JsonNode.class)
                                .getStatusCode()
                                .value())
                .isEqualTo(404);
        var pending = apply("Corrected product");
        assertThat(pending.status()).isEqualTo("PENDING_REVIEW");
        assertThat(pending.applicationNo()).isEqualTo("1");
        assertThat(pending.submittedRevision()).isEqualTo("1");
        assertThat(pending.requestedAt()).isNotBlank();
        assertThat(pending.applicationStale()).isFalse();
        assertThat(lifecycle.apply(ACTOR, spu, "1", "Corrected product")).isEqualTo(pending);
        assertThat(audits()).isEqualTo(2);
        status(409, () -> lifecycle.apply(ACTOR, spu, "1", "Different text"));
        status(409, () -> lifecycle.statusPlatform(PLATFORM, spu, "PUBLISHED", null));
        lifecycle.review(PLATFORM, spu, "1", "APPROVE", null);
        var approved = lifecycle.get(ACTOR, spu);
        assertThat(approved.status()).isEqualTo("PUBLISHED");
        assertThat(approved.violationReason()).isNull();
        assertThat(approved.reviewDecision()).isEqualTo("APPROVED");
        assertThat(approved.reviewedAt()).isNotBlank();
        var publicDetail =
                http.getForEntity(
                        "/mall4cloud_product/ua/spu/prod_info?spuId=" + spu, JsonNode.class);
        assertThat(publicDetail.getStatusCode().value()).isEqualTo(200);
        assertThat(publicDetail.getBody().has("violationReason")).isFalse();
        assertNoAllocation();
    }

    @Test
    void rejectionRetainsOriginalReasonAndRequiresNewRevisionBeforeReapplication() {
        block();
        apply("Please review");
        lifecycle.review(PLATFORM, spu, "1", "REJECT", "Fix the details");
        var rejected = lifecycle.get(ACTOR, spu);
        assertThat(rejected.status()).isEqualTo("VIOLATION");
        assertThat(rejected.violationReason()).isEqualTo("Original violation");
        assertThat(rejected.reviewDecision()).isEqualTo("REJECTED");
        assertThat(rejected.reviewNote()).isEqualTo("Fix the details");
        assertThat(rejected.submittedRevision()).isEqualTo("1");
        var rejectedRow = product();
        long rejectedAudits = audits();
        block();
        assertThat(product()).isEqualTo(rejectedRow);
        assertThat(lifecycle.get(ACTOR, spu)).isEqualTo(rejected);
        assertThat(audits()).isEqualTo(rejectedAudits);
        status(409, () -> lifecycle.apply(ACTOR, spu, "1", "Try again"));
        quickEdit();
        var pending = apply("Details fixed");
        assertThat(pending.contentRevision()).isEqualTo("2");
        assertThat(pending.applicationNo()).isEqualTo("2");
        assertThat(pending.reviewDecision()).isNull();
        assertThat(pending.reviewNote()).isNull();
        assertThat(pending.reviewedAt()).isNull();
        status(409, () -> lifecycle.review(PLATFORM, spu, "1", "APPROVE", null));
        lifecycle.review(PLATFORM, spu, "2", "APPROVE", "Looks good");
        assertThat(lifecycle.get(ACTOR, spu).published()).isTrue();
        assertNoAllocation();
    }

    @Test
    void decidedApplicationRetriesNeverRepublishAfterOrdinaryUnpublishOrEdit() {
        block();
        apply("Review");
        lifecycle.review(PLATFORM, spu, "1", "APPROVE", "Accepted");
        lifecycle.status(ACTOR, spu, "UNPUBLISHED", null);
        quickEdit();
        var before = product();
        long audits = audits();
        lifecycle.review(PLATFORM, spu, "1", "APPROVE", "Accepted");
        assertThat(product()).isEqualTo(before);
        assertThat(audits()).isEqualTo(audits);
        status(409, () -> lifecycle.review(PLATFORM, spu, "1", "APPROVE", "Changed note"));
        status(409, () -> lifecycle.review(PLATFORM, spu, "1", "REJECT", "No"));
        block();
        status(409, () -> lifecycle.review(PLATFORM, spu, "1", "APPROVE", "Accepted"));
        assertThat(lifecycle.get(ACTOR, spu).applicationNo()).isEqualTo("1");
        assertThat(lifecycle.get(ACTOR, spu).reviewDecision()).isNull();
    }

    @Test
    void fullAndQuickSavesAdvanceRevisionPreservePendingMetadataAndMakeReviewsStale() {
        block();
        var first = apply("Review original");
        publication.update(ACTOR, spu, input(sku));
        var edited = lifecycle.get(ACTOR, spu);
        assertThat(edited.contentRevision()).isEqualTo("2");
        assertThat(edited.applicationStale()).isTrue();
        assertThat(edited.status()).isEqualTo("PENDING_REVIEW");
        assertThat(edited.applicationNo()).isEqualTo("1");
        assertThat(edited.applicationText()).isEqualTo(first.applicationText());
        assertThat(edited.requestedAt()).isEqualTo(first.requestedAt());
        assertThat(edited.violationReason()).isEqualTo(first.violationReason());
        status(409, () -> lifecycle.review(PLATFORM, spu, "1", "REJECT", "Stale"));
        status(409, () -> lifecycle.review(PLATFORM, spu, "1", "APPROVE", null));
        status(409, () -> lifecycle.apply(ACTOR, spu, "1", "Old revision"));
        var second = apply("Review updated");
        assertThat(second.applicationNo()).isEqualTo("2");
        assertThat(second.submittedRevision()).isEqualTo("2");
        quickEdit();
        assertThat(lifecycle.get(ACTOR, spu).contentRevision()).isEqualTo("3");
        assertThat(lifecycle.get(ACTOR, spu).applicationStale()).isTrue();
        status(409, () -> lifecycle.review(PLATFORM, spu, "2", "APPROVE", null));
        apply("Third revision");
        lifecycle.review(PLATFORM, spu, "3", "APPROVE", null);
        assertThat(lifecycle.get(ACTOR, spu).contentRevision()).isEqualTo("3");
        assertNoAllocation();
    }

    @Test
    void categoriesBrandAndSkuAreRevalidatedOnPublishApplyAndApproval() {
        lifecycle.status(ACTOR, spu, "UNPUBLISHED", null);
        for (String disable :
                List.of(
                        "UPDATE product_category SET status=0 WHERE category_id=701",
                        "UPDATE product_category SET status=0 WHERE category_id=702",
                        "UPDATE product_category SET status=0 WHERE category_id=711",
                        "UPDATE product_category SET status=0 WHERE category_id=712",
                        "UPDATE product_brand SET status=0 WHERE brand_id=801")) {
            db.update(disable);
            status(409, () -> lifecycle.status(ACTOR, spu, "PUBLISHED", null));
            db.update("UPDATE product_category SET status=1");
            db.update("UPDATE product_brand SET status=1");
        }
        block();
        db.update("UPDATE product_sku SET price_fen=NULL WHERE sku_id=?", sku);
        status(409, () -> apply("Incomplete"));
        db.update("UPDATE product_sku SET price_fen=1234 WHERE sku_id=?", sku);
        apply("Valid request");
        db.update("UPDATE product_brand SET status=0 WHERE brand_id=801");
        var before = product();
        status(409, () -> lifecycle.review(PLATFORM, spu, "1", "APPROVE", null));
        assertThat(product()).isEqualTo(before);
        assertThat(
                        db.queryForObject(
                                "SELECT status FROM product_brand WHERE brand_id=801",
                                Boolean.class))
                .isFalse();
        db.update("UPDATE product_brand SET status=1 WHERE brand_id=801");
        db.update("DELETE FROM product_platform_attr_category WHERE attr_id=901");
        status(409, () -> lifecycle.review(PLATFORM, spu, "1", "APPROVE", null));
        assertNoAllocation();
    }

    @Test
    void categoryCascadeKeepsViolationAndSubmissionWithoutAutomaticRestoration() {
        block();
        var pending = apply("Review");
        categories.status(ACTOR, "711", 0);
        var after = lifecycle.get(ACTOR, spu);
        assertThat(after).isEqualTo(pending);
        categories.status(ACTOR, "711", 1);
        assertThat(lifecycle.get(ACTOR, spu)).isEqualTo(pending);
        lifecycle.review(PLATFORM, spu, "1", "APPROVE", null);
        categories.status(ACTOR, "711", 0);
        assertThat(lifecycle.get(ACTOR, spu).status()).isEqualTo("UNPUBLISHED");
        categories.status(ACTOR, "711", 1);
        assertThat(lifecycle.get(ACTOR, spu).published()).isFalse();
    }

    @Test
    void legacyOwnershipAllowsReadAndTakedownButNeverInventsPublishableMetadata() {
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,shop_id,name,description,detail_images,thumbnails,published)"
                    + " VALUES(301,77,'Owned legacy','','[]','[]',FALSE),(401,NULL,'Unowned"
                    + " legacy','','[]','[]',TRUE),(501,88,'Other shop','','[]','[]',FALSE)");
        assertThat(lifecycle.get(ACTOR, "301").status()).isEqualTo("UNPUBLISHED");
        assertThat(lifecycle.getPlatform(PLATFORM, "401").status()).isEqualTo("PUBLISHED");
        status(404, () -> lifecycle.get(ACTOR, "401"));
        status(404, () -> lifecycle.get(ACTOR, "501"));
        status(404, () -> lifecycle.status(ACTOR, "501", "UNPUBLISHED", null));
        status(404, () -> lifecycle.getPlatform(PLATFORM, "999"));
        lifecycle.statusPlatform(PLATFORM, "401", "UNPUBLISHED", null);
        status(409, () -> lifecycle.statusPlatform(PLATFORM, "401", "PUBLISHED", null));
        status(409, () -> lifecycle.status(ACTOR, "301", "PUBLISHED", null));
        lifecycle.statusPlatform(PLATFORM, "401", "VIOLATION", "Legacy violation");
        lifecycle.statusPlatform(PLATFORM, "301", "VIOLATION", "Legacy violation");
        status(409, () -> lifecycle.apply(ACTOR, "301", "1", "Cannot migrate by applying"));
        assertThat(lifecycle.getPlatform(PLATFORM, "401").shopId()).isNull();
        assertNoAllocation();
    }

    @Test
    void cartAndPublicVisibilityFollowPublicationWithoutExposingPrivateModerationFields() {
        var change =
                new MemberShoppingCart.Change(
                        MemberShoppingCart.Action.ADD,
                        spu,
                        sku,
                        null,
                        2,
                        MemberShoppingCart.Delivery.EXPRESS);
        cart.change("1001", "lifecycle-cart", change);
        assertThat(cart.quote("1001").originalAmountFen()).isEqualTo("2468");
        block();
        var item = cart.info("1001").shops().get(0).items().get(0);
        assertThat(item.invalidReason()).isEqualTo("UNPUBLISHED");
        status(409, () -> cart.quote("1001"));
        var cartBody = json.valueToTree(cart.info("1001")).toString();
        assertThat(cartBody)
                .doesNotContain("Original violation", "violationReason", "applicationText");
        apply("Review");
        lifecycle.review(PLATFORM, spu, "1", "APPROVE", null);
        assertThat(cart.quote("1001").originalAmountFen()).isEqualTo("2468");
        assertThat(cart.count("1001").count()).isEqualTo("2");
    }

    @Test
    void eachAuditFailureRollsBackStatusApplicationAndReviewTogetherWithRevisionMetadata() {
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_lifecycle_audit"
                        + " CHECK(action NOT IN"
                        + " ('SPU_STATUS_CHANGE','SPU_RELIST_APPLY','SPU_RELIST_REVIEW'))");
        try {
            var before = product();
            assertThatThrownBy(this::block).isInstanceOf(DataAccessException.class);
            assertThat(product()).isEqualTo(before);
            assertThat(audits()).isZero();
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_lifecycle_audit");
        }
        block();
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_lifecycle_audit"
                        + " CHECK(action <> 'SPU_RELIST_APPLY')");
        try {
            var before = product();
            assertThatThrownBy(() -> apply("Review")).isInstanceOf(DataAccessException.class);
            assertThat(product()).isEqualTo(before);
            assertThat(audits()).isEqualTo(1);
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_lifecycle_audit");
        }
        apply("Review");
        db.execute(
                "ALTER TABLE product_catalog_audit ADD CONSTRAINT reject_lifecycle_audit"
                        + " CHECK(action <> 'SPU_RELIST_REVIEW')");
        try {
            var before = product();
            assertThatThrownBy(() -> lifecycle.review(PLATFORM, spu, "1", "APPROVE", null))
                    .isInstanceOf(DataAccessException.class);
            assertThat(product()).isEqualTo(before);
            assertThat(audits()).isEqualTo(2);
        } finally {
            db.execute("ALTER TABLE product_catalog_audit DROP CHECK reject_lifecycle_audit");
        }
    }

    @Test
    void exactHttpRealmMethodsPathsAndPermissionsCoverCompleteReviewFlow() {
        var read = request(HttpMethod.GET, STATUS + "?spuId=" + spu, null, "merchant", null);
        assertThat(read.getStatusCode().value()).isEqualTo(200);
        assertThat(read.getHeaders().getCacheControl()).isEqualTo("no-store");
        verify(access).require("Bearer merchant", "product:spu:status:read", "GET", STATUS);
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        STATUS + "?spuId=" + spu,
                                        null,
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(200);
        verify(platformAccess).require("Bearer platform", "product:spu:status:read", "GET", STATUS);
        var blocked =
                request(
                        HttpMethod.PUT,
                        STATUS,
                        Map.of("spuId", spu, "status", "VIOLATION", "reason", "HTTP violation"),
                        "platform",
                        "PLATFORM");
        assertThat(blocked.getStatusCode().value()).isEqualTo(204);
        assertThat(blocked.getBody()).isNull();
        assertThat(blocked.getHeaders().getCacheControl()).isEqualTo("no-store");
        verify(platformAccess).require("Bearer platform", "product:spu:status", "PUT", STATUS);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        STATUS,
                                        statusBody("UNPUBLISHED"),
                                        "merchant",
                                        "MERCHANT")
                                .getStatusCode()
                                .value())
                .isEqualTo(204);
        verify(access).require("Bearer merchant", "product:spu:status", "PUT", STATUS);
        var applied =
                request(
                        HttpMethod.POST,
                        APPLY,
                        applicationBody("1", "HTTP application"),
                        "merchant",
                        null);
        assertThat(applied.getStatusCode().value()).isEqualTo(200);
        assertThat(applied.getBody().get("applicationNo").asText()).isEqualTo("1");
        verify(access).require("Bearer merchant", "product:spu:relisting:apply", "POST", APPLY);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        REVIEW,
                                        reviewBody("1", "APPROVE", null),
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(204);
        verify(platformAccess)
                .require("Bearer platform", "product:spu:relisting:review", "PUT", REVIEW);
        assertThat(
                        db.queryForList(
                                "SELECT staff_id,shop_id,action FROM product_catalog_audit WHERE"
                                        + " action IN ('SPU_STATUS_CHANGE','SPU_RELIST_REVIEW')"))
                .allSatisfy(
                        row ->
                                assertThat(row)
                                        .containsEntry("staff_id", 9003L)
                                        .containsEntry("shop_id", 0L));
        assertNoAllocation();
    }

    @Test
    void allEndpointsAuthenticateBeforeParsingMediaBodiesAndNeverFallbackRealms() {
        for (String token : new String[] {null, "member", "platform", "forbidden"}) {
            int expected = "forbidden".equals(token) ? 403 : 401;
            for (String path : List.of(STATUS, APPLY)) {
                var response =
                        request(
                                path.equals(STATUS) ? HttpMethod.PUT : HttpMethod.POST,
                                path + "?bad=1",
                                "invalid",
                                token,
                                null,
                                MediaType.TEXT_PLAIN);
                assertThat(response.getStatusCode().value())
                        .as(path + ":" + token)
                        .isEqualTo(expected);
                assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            }
        }
        assertThat(
                        request(
                                        HttpMethod.POST,
                                        APPLY,
                                        applicationBody("1", "Review"),
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        for (String realm : new String[] {null, "MERCHANT"})
            assertThat(
                            request(
                                            HttpMethod.PUT,
                                            REVIEW,
                                            "invalid",
                                            "merchant",
                                            realm,
                                            MediaType.TEXT_PLAIN)
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(401);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        REVIEW,
                                        "invalid",
                                        "merchant",
                                        "PLATFORM",
                                        MediaType.TEXT_PLAIN)
                                .getStatusCode()
                                .value())
                .isEqualTo(401);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        STATUS,
                                        Map.of("spuId", spu, "status", "VIOLATION", "reason", "No"),
                                        "merchant",
                                        null)
                                .getStatusCode()
                                .value())
                .isEqualTo(403);
        assertThat(audits()).isZero();
    }

    @Test
    void strictHttpStatusRejectsBodyQueryMediaUnknownDuplicateNullAndCoercedFields() {
        var before = product();
        for (String raw :
                List.of(
                        "{}",
                        "null",
                        "[]",
                        "{\"spuId\":1,\"status\":\"PUBLISHED\"}",
                        "{\"spuId\":\"" + spu + "\",\"status\":null}",
                        "{\"spuId\":\""
                                + spu
                                + "\",\"status\":\"PUBLISHED\",\"status\":\"UNPUBLISHED\"}",
                        "{\"spuId\":\""
                                + spu
                                + "\",\"status\":\"PUBLISHED\",\"reason\":\"unexpected\"}",
                        "{\"spuId\":\"" + spu + "\",\"status\":\"VIOLATION\",\"reason\":\" \"}",
                        "{\"spuId\":\"" + spu + "\",\"status\":\"UNPUBLISHED\",\"shopId\":\"77\"}",
                        "{\"spuId\":\"" + spu + "\",\"status\":\"UNPUBLISHED\"} {}"))
            assertThat(
                            request(HttpMethod.PUT, STATUS, raw, "platform", "PLATFORM")
                                    .getStatusCode()
                                    .value())
                    .as(raw)
                    .isEqualTo(400);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        STATUS + "?spuId=" + spu,
                                        statusBody("UNPUBLISHED"),
                                        "merchant",
                                        null)
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        STATUS,
                                        "{\"spuId\":\"" + spu + "\",\"status\":\"UNPUBLISHED\"}",
                                        "merchant",
                                        null,
                                        MediaType.TEXT_PLAIN)
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(request(HttpMethod.PUT, STATUS, " ", "merchant", null).getStatusCode().value())
                .isEqualTo(400);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        STATUS,
                                        "{\"spuId\":\""
                                                + spu
                                                + "\",\"status\":\"VIOLATION\",\"reason\":\""
                                                + "a".repeat(17000)
                                                + "\"}",
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        for (String query :
                List.of(
                        "",
                        "?spuId=01",
                        "?spuId=0",
                        "?spuId=9223372036854775808",
                        "?spuId=" + spu + "&spuId=" + spu,
                        "?spuId=" + spu + "&shopId=77"))
            assertThat(
                            request(HttpMethod.GET, STATUS + query, null, "merchant", null)
                                    .getStatusCode()
                                    .value())
                    .isEqualTo(400);
        assertThat(
                        request(HttpMethod.GET, STATUS + "?spuId=" + spu, " ", "merchant", null)
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(
                        request(
                                        HttpMethod.GET,
                                        STATUS,
                                        "spuId=" + spu,
                                        "merchant",
                                        null,
                                        MediaType.APPLICATION_FORM_URLENCODED)
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(product()).isEqualTo(before);
        assertThat(audits()).isZero();
    }

    @Test
    void directDomainRejectsMalformedTransitionsReasonsAndRevisionInputs() {
        for (String invalid : List.of("0", "01", "-1", "9223372036854775808", " ")) {
            status(400, () -> lifecycle.get(ACTOR, invalid));
            status(400, () -> lifecycle.statusPlatform(PLATFORM, invalid, "UNPUBLISHED", null));
        }
        status(400, () -> lifecycle.status(ACTOR, spu, "UNKNOWN", null));
        status(400, () -> lifecycle.statusPlatform(PLATFORM, spu, "VIOLATION", null));
        status(400, () -> lifecycle.statusPlatform(PLATFORM, spu, "VIOLATION", " "));
        status(400, () -> lifecycle.statusPlatform(PLATFORM, spu, "VIOLATION", "x".repeat(1001)));
        status(400, () -> lifecycle.status(ACTOR, spu, "UNPUBLISHED", "Forbidden reason"));
        status(409, () -> lifecycle.apply(ACTOR, spu, "1", "No violation"));
        assertThat(audits()).isZero();
        block();
        status(400, () -> lifecycle.apply(ACTOR, spu, "01", "Review"));
        status(400, () -> lifecycle.apply(ACTOR, spu, "1", " "));
        status(400, () -> lifecycle.apply(ACTOR, spu, "1", "x".repeat(1001)));
        status(409, () -> lifecycle.apply(ACTOR, spu, "2", "Wrong revision"));
        apply("Review");
        status(400, () -> lifecycle.review(PLATFORM, spu, "1", "REJECT", null));
        status(400, () -> lifecycle.review(PLATFORM, spu, "1", "APPROVE", "x".repeat(1001)));
        status(409, () -> lifecycle.review(PLATFORM, spu, "2", "APPROVE", null));
        assertThat(audits()).isEqualTo(2);
        assertThat(lifecycle.get(ACTOR, spu).status()).isEqualTo("PENDING_REVIEW");
    }

    @Test
    void strictApplicationAndReviewPayloadsRejectMissingNullRevisionTypeAndDecisionErrors() {
        block();
        for (String raw :
                List.of(
                        "{}",
                        "{\"spuId\":\""
                                + spu
                                + "\",\"contentRevision\":1,\"applicationText\":\"Review\"}",
                        "{\"spuId\":\""
                                + spu
                                + "\",\"contentRevision\":\"01\",\"applicationText\":\"Review\"}",
                        "{\"spuId\":\""
                                + spu
                                + "\",\"contentRevision\":\"1\",\"applicationText\":null}",
                        "{\"spuId\":\""
                                + spu
                                + "\",\"contentRevision\":\"1\",\"applicationText\":\" \"}",
                        "{\"spuId\":\""
                                + spu
                                + "\",\"contentRevision\":\"1\",\"applicationText\":\"Review\",\"staffId\":\"1\"}"))
            assertThat(
                            request(HttpMethod.POST, APPLY, raw, "merchant", null)
                                    .getStatusCode()
                                    .value())
                    .as(raw)
                    .isEqualTo(400);
        apply("Review");
        var before = product();
        for (Map<String, Object> body :
                List.of(
                        reviewBody("0", "APPROVE", null),
                        reviewBody("01", "APPROVE", null),
                        reviewBody("1", "REJECT", null),
                        reviewBody("1", "REJECT", " "),
                        reviewBody("1", "APPROVED", null),
                        reviewBody("1", "APPROVE", " ")))
            assertThat(
                            request(HttpMethod.PUT, REVIEW, body, "platform", "PLATFORM")
                                    .getStatusCode()
                                    .value())
                    .as(body.toString())
                    .isEqualTo(400);
        assertThat(
                        request(
                                        HttpMethod.PUT,
                                        REVIEW,
                                        "{\"spuId\":\""
                                                + spu
                                                + "\",\"applicationNo\":1,\"decision\":\"APPROVE\"}",
                                        "platform",
                                        "PLATFORM")
                                .getStatusCode()
                                .value())
                .isEqualTo(400);
        assertThat(product()).isEqualTo(before);
    }

    @Test
    void waitingReviewUsesLatestRevisionAfterShopLockAndRejectsStaleApproval() throws Exception {
        waitAndMutate(false);
    }

    @Test
    void waitingReviewUsesLatestApplicationAfterGlobalLockAndRejectsSupersededApproval()
            throws Exception {
        waitAndMutate(true);
    }

    private void waitAndMutate(boolean global) throws Exception {
        block();
        apply("Review");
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
                                                    tx -> {
                                                        db.queryForObject(
                                                                "SELECT shop_id FROM"
                                                                    + " product_catalog_lock WHERE"
                                                                    + " shop_id=? FOR UPDATE",
                                                                Long.class,
                                                                global ? 0 : 77);
                                                        db.update(
                                                                global
                                                                        ? "UPDATE product_spu SET"
                                                                              + " application_no=2"
                                                                              + " WHERE spu_id=?"
                                                                        : "UPDATE product_spu SET"
                                                                              + " content_revision=2"
                                                                              + " WHERE spu_id=?",
                                                                spu);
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
                                status(
                                        409,
                                        () ->
                                                lifecycle.review(
                                                        PLATFORM, spu, "1", "APPROVE", null));
                            });
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> contender.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            contender.get(10, TimeUnit.SECONDS);
            assertThat(lifecycle.get(ACTOR, spu).published()).isFalse();
            assertThat(audits()).isEqualTo(2);
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
