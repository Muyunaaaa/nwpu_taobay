package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.cart.MemberShoppingCart;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductPlatformActor;
import com.nwpu.taobay.product.membersecurity.ProductMemberAccess;
import com.nwpu.taobay.product.publication.ProductDeletion;
import com.nwpu.taobay.product.publication.ProductPublication;
import com.nwpu.taobay.product.publication.ProductQuickEdit;
import com.nwpu.taobay.product.stock.SkuStockLocks;
import com.nwpu.taobay.product.stock.SkuStockLocks.Item;
import com.nwpu.taobay.product.stock.SkuStockLocks.Status;
import com.nwpu.taobay.product.stock.StockLockExpiry;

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

import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;

@ActiveProfiles("product-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///sku_stock_lock_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test",
            "product.order-service-token=" + SkuStockLockTests.TOKEN
        })
class SkuStockLockTests {
    static final String TOKEN = "stock-test-only-12345678901234567890";
    private static final String PATH = "/mall4cloud_product/a/sku_stock_lock";
    private static final String MEMBER = "9007199254740993";
    private static final ProductActor SHOP = new ProductActor("3", "77", "1");
    private static final Item A = new Item("11", "101", 3);
    private static final Item B = new Item("22", "202", 1);
    @Autowired SkuStockLocks locks;
    @Autowired StockLockExpiry expiry;
    @Autowired JdbcTemplate db;
    @Autowired TestRestTemplate http;
    @Autowired MemberShoppingCart cart;
    @Autowired ProductPublication publication;
    @Autowired ProductDeletion deletion;
    @Autowired ProductQuickEdit quickEdit;
    @MockitoBean ProductMemberAccess access;

    @BeforeEach
    void setup() {
        when(access.require("Bearer owner")).thenReturn(MEMBER);
        when(access.require("Bearer other")).thenReturn("2");
        when(access.require(null)).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        db.update("DELETE FROM product_sku_stock_lock");
        db.update("DELETE FROM product_member_cart_item");
        db.update("DELETE FROM product_member_cart_request");
        db.update("DELETE FROM product_sku");
        db.update("DELETE FROM product_spu");
        db.update("""
                INSERT INTO product_spu(spu_id,shop_id,name,description,detail_images,thumbnails,
                                        published,basic_attributes,sales_attributes,total_stock)
                VALUES(11,77,'A','','[]','[]',TRUE,'[]','[]',10),
                      (22,88,'B','','[]','[]',TRUE,'[]','[]',1)
                """);
        db.update("""
                INSERT INTO product_sku(sku_id,spu_id,specs,price,price_fen,available_stock)
                VALUES(101,11,'{}',12,1200,10),(202,22,'{}',8,800,1)
                """);
    }

    private void stock(int available, int locked, long total) {
        assertThat(db.queryForMap("""
                SELECT available_stock,locked_stock,total_stock FROM product_sku s
                JOIN product_spu p ON p.spu_id=s.spu_id WHERE s.sku_id=101
                """)).containsEntry("available_stock", available)
                .containsEntry("locked_stock", locked)
                .containsEntry("total_stock", total);
    }

    private static void rejects(int code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(code));
    }

    @Test
    void reserveAndConfirmExactlyOnceEvenWithReorderedRetries() {
        var receipt = locks.reserve("ORD1", MEMBER, List.of(B, A));
        assertThat(receipt.items()).containsExactly(A, B);
        assertThat(Duration.between(receipt.createdAt(), receipt.expiresAt())).isEqualTo(Duration.ofMinutes(30));
        assertThat(locks.reserve("ORD1", MEMBER, List.of(A, B))).isEqualTo(receipt);
        rejects(409, () -> locks.reserve("ORD1", "2", List.of(A, B)));
        rejects(409, () -> locks.reserve("ORD1", MEMBER, List.of(A)));
        stock(7, 3, 10);
        locks.confirm("ORD1");
        locks.confirm("ORD1");
        locks.expire("ORD1");
        rejects(409, () -> locks.release("ORD1"));
        assertThat(locks.reserve("ORD1", MEMBER, List.of(A, B)).status()).isEqualTo(Status.CONFIRMED);
        stock(7, 0, 7);
        assertThat(db.queryForObject("SELECT total_stock FROM product_spu WHERE spu_id=22", Long.class))
                .isZero();
    }

    @Test
    void deadlineMatchesTheDatabaseInstantAcrossServerAndClientTimeZones() {
        var receipt = locks.reserve("ORD1", MEMBER, List.of(A));
        long deadline = db.queryForObject(
                "SELECT FLOOR(UNIX_TIMESTAMP(expires_at)) FROM product_sku_stock_lock", Long.class);
        assertThat(receipt.expiresAt().getEpochSecond()).isEqualTo(deadline);
    }

    @Test
    void cancellationRestoresOnlyItsOwnUnitsEvenAfterUnpublishing() {
        locks.reserve("ORD1", MEMBER, List.of(A));
        locks.reserve("ORD2", "2", List.of(A));
        db.update("UPDATE product_spu SET published=FALSE WHERE spu_id=11");
        locks.release("ORD1");
        locks.release("ORD1");
        rejects(409, () -> locks.confirm("ORD1"));
        assertThat(locks.reserve("ORD1", MEMBER, List.of(A)).status()).isEqualTo(Status.RELEASED);
        stock(7, 3, 10);
        locks.confirm("ORD2");
        stock(7, 0, 7);
    }

    @Test
    void expiredOrdersCannotBePaidAndRepeatedSweepsDoNotInflateStock() {
        locks.reserve("old", MEMBER, List.of(A));
        locks.reserve("fresh", MEMBER, List.of(A));
        locks.expire("fresh");
        db.update("UPDATE product_sku_stock_lock SET expires_at=NOW()-INTERVAL 1 MINUTE WHERE order_no='old'");
        rejects(409, () -> locks.confirm("old"));
        expiry.releaseExpired();
        expiry.releaseExpired();
        locks.release("old");
        assertThat(locks.get(MEMBER, "old").status()).isEqualTo(Status.EXPIRED);
        assertThat(locks.get(MEMBER, "fresh").status()).isEqualTo(Status.LOCKED);
        stock(7, 3, 10);
    }

    @Test
    void invalidAndInsufficientLinesRollBackAllItems() {
        rejects(400, () -> locks.reserve("bad", MEMBER, List.of(A, A)));
        rejects(400, () -> locks.reserve("bad", MEMBER, List.of(new Item("11", "101", 0))));
        rejects(400, () -> locks.reserve("bad", MEMBER, List.of()));
        rejects(400, () -> locks.reserve("bad", MEMBER, List.of(new Item("11", "01", 1))));
        rejects(409, () -> locks.reserve("bad", MEMBER, List.of(new Item("11", "101", 11))));
        rejects(409, () -> locks.reserve("bad", MEMBER, List.of(A, new Item("11", "202", 1))));
        rejects(409, () -> locks.reserve("bad", MEMBER, List.of(A, new Item("22", "202", 2))));
        db.update("UPDATE product_spu SET published=FALSE WHERE spu_id=22");
        rejects(409, () -> locks.reserve("bad", MEMBER, List.of(A, B)));
        stock(10, 0, 10);
        assertThat(locks.list(MEMBER, 1, 10)).isEmpty();
        rejects(404, () -> locks.confirm("unknown"));
    }

    @Test
    void failedFinalizationRollsBackStatusAndPreviouslyUpdatedLines() {
        locks.reserve("ORD1", MEMBER, List.of(A, B));
        db.update("UPDATE product_sku SET locked_stock=0 WHERE sku_id=202");
        rejects(409, () -> locks.confirm("ORD1"));
        rejects(409, () -> locks.release("ORD1"));
        stock(7, 3, 10);
        assertThat(locks.get(MEMBER, "ORD1").status()).isEqualTo(Status.LOCKED);
    }

    @Test
    void detailCartAndMerchantEditRespectReservationsAndBlockDeletion() {
        cart.change(MEMBER, "add", new MemberShoppingCart.Change(
                MemberShoppingCart.Action.ADD, "11", "101", null, 8, MemberShoppingCart.Delivery.EXPRESS));
        locks.reserve("ORD1", MEMBER, List.of(A));
        var detail = http.getForObject("/mall4cloud_product/ua/spu/prod_info?spuId=11", JsonNode.class);
        assertThat(detail.at("/skus/0/availableStock").asInt()).isEqualTo(7);
        assertThat(cart.expired(MEMBER).items().get(0).invalidReason()).isEqualTo("INSUFFICIENT_STOCK");
        rejects(409, () -> cart.quote(MEMBER));
        assertThat(publication.get(SHOP, "11").skus().get(0).stock()).isEqualTo(10);
        quickEdit.update(SHOP, "11", new ProductQuickEdit.Input(
                null, null, List.of(new ProductQuickEdit.SkuChange("101", null, 12))));
        stock(9, 3, 12);
        rejects(409, () -> deletion.delete(SHOP, "11"));
        rejects(409, () -> deletion.deletePlatform(new ProductPlatformActor("9", "1"), "11"));
        locks.release("ORD1");
        stock(12, 0, 12);
        deletion.delete(SHOP, "11");
        assertThat(locks.get(MEMBER, "ORD1").items()).containsExactly(A);
    }

    private List<Integer> race(Runnable first, Runnable second) throws Exception {
        var ready = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var tasks = List.of(first, second).stream().map(action -> pool.submit(() -> {
                ready.await(10, TimeUnit.SECONDS);
                try {
                    action.run();
                    return 200;
                } catch (ResponseStatusException failure) {
                    return failure.getStatusCode().value();
                }
            })).toList();
            return List.of(tasks.get(0).get(15, TimeUnit.SECONDS), tasks.get(1).get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentBuyersCannotBothReserveTheLastUnit() throws Exception {
        assertThat(race(() -> locks.reserve("first", MEMBER, List.of(B)),
                        () -> locks.reserve("second", "2", List.of(B))))
                .containsExactlyInAnyOrder(200, 409);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_sku_stock_lock", Integer.class))
                .isEqualTo(1);
        assertThat(db.queryForMap("SELECT available_stock,locked_stock FROM product_sku WHERE sku_id=202"))
                .containsEntry("available_stock", 0).containsEntry("locked_stock", 1);
    }

    @Test
    void concurrentRetriesAndCompetingPaymentAndCancelAreAtomic() throws Exception {
        Runnable reserve = () -> locks.reserve("same", MEMBER, List.of(A));
        assertThat(race(reserve, reserve)).containsExactly(200, 200);
        stock(7, 3, 10);
        assertThat(race(() -> locks.confirm("same"), () -> locks.release("same")))
                .containsExactlyInAnyOrder(200, 409);
        var result = locks.get(MEMBER, "same").status();
        assertThat(result).isIn(Status.CONFIRMED, Status.RELEASED);
        if (result == Status.CONFIRMED) stock(7, 0, 7);
        else stock(10, 0, 10);
    }

    private ResponseEntity<JsonNode> request(HttpMethod method, String query, String body, String auth) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if ("service".equals(auth)) headers.set("X-Order-Service-Token", TOKEN);
        else if (auth != null) headers.setBearerAuth(auth);
        return http.exchange(PATH + query, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private static final String BODY = """
            {"orderNo":"ORD1","memberId":"9007199254740993",
             "items":[{"spuId":"11","skuId":"101","quantity":3}]}
            """;

    @Test
    void fiveOperationsEnforceServiceWritesAndMemberScopedReads() {
        for (var method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE))
            assertThat(request(method, "", "invalid", "owner").getStatusCode().value()).isEqualTo(403);
        assertThat(request(HttpMethod.GET, "", null, null).getStatusCode().value()).isEqualTo(401);
        var created = request(HttpMethod.POST, "", BODY, "service");
        assertThat(created.getStatusCode().value()).isEqualTo(200);
        assertThat(created.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(created.getBody().path("status").asText()).isEqualTo("LOCKED");
        assertThat(created.getBody().path("memberId").asText()).isEqualTo(MEMBER);
        var single = request(HttpMethod.GET, "?orderNo=ORD1", null, "owner");
        assertThat(single.getBody()).isEqualTo(created.getBody());
        assertThat(request(HttpMethod.GET, "?orderNo=ORD1", null, "other").getStatusCode().value())
                .isEqualTo(404);
        assertThat(request(HttpMethod.GET, "", null, "other").getBody().size()).isZero();
        assertThat(request(HttpMethod.GET, "?page=1&size=1", null, "owner").getBody().get(0))
                .isEqualTo(created.getBody());
        String payment = "{\"orderNo\":\"ORD1\",\"status\":\"CONFIRMED\"}";
        assertThat(request(HttpMethod.PUT, "", payment, "service").getStatusCode().value()).isEqualTo(204);
        assertThat(request(HttpMethod.DELETE, "?orderNo=ORD1", null, "service").getStatusCode().value())
                .isEqualTo(409);
        locks.reserve("ORD2", MEMBER, List.of(A));
        assertThat(request(HttpMethod.DELETE, "?orderNo=ORD2", null, "service").getStatusCode().value())
                .isEqualTo(204);
        stock(7, 0, 7);
    }

    @Test
    void rejectsInvalidJsonAndSelectorsBeforeAnyMutation() {
        for (String body : List.of(
                BODY.replace("\"101\"", "101"),
                BODY.replace(":3}", ":3.0}"),
                BODY.replace(":3}", ":\"3\"}"),
                BODY.replace(":3}", ":3,\"quantity\":2}"),
                BODY.replace(":3}", ":3,\"stock\":1}"),
                BODY.replace("ORD1", " bad"),
                BODY + "{}")) {
            assertThat(request(HttpMethod.POST, "", body, "service").getStatusCode().value())
                    .as(body).isEqualTo(400);
        }
        for (String query : List.of("?memberId=2", "?orderNo=a&orderNo=b", "?orderNo=a&page=1",
                "?size=101", "?page=0", "?size=1&size=2"))
            assertThat(request(HttpMethod.GET, query, null, "owner").getStatusCode().value())
                    .as(query).isEqualTo(400);
        stock(10, 0, 10);
        assertThat(locks.list(MEMBER, 1, 10)).isEmpty();
    }
}
