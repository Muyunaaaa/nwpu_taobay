package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.cart.MemberShoppingCart;
import com.nwpu.taobay.product.cart.MemberShoppingCart.*;
import com.nwpu.taobay.product.membersecurity.ProductMemberAccess;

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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.concurrent.*;

@ActiveProfiles("product-db")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///member_shopping_cart_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class MemberShoppingCartTests {
    private static final String BASE = "/mall4cloud_product/a/shop_cart";
    @Autowired MemberShoppingCart cart;
    @MockitoSpyBean JdbcTemplate db;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired com.nwpu.taobay.product.common.CatalogLock catalogs;
    @Autowired TestRestTemplate http;
    @MockitoBean ProductMemberAccess access;

    @BeforeEach
    void fixtures() {
        reset(access);
        db.update("DELETE FROM product_member_cart_request");
        db.update("DELETE FROM product_member_cart_item");
        db.update("DELETE FROM product_spu_attr_reference");
        db.update("DELETE FROM product_sku");
        db.update("DELETE FROM product_spu");
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,shop_id,name,main_image,description,detail_images,thumbnails,published)"
                    + " VALUES(31,77,'Product','/main','','[]','[]',TRUE),(41,88,'Other"
                    + " shop','/other','','[]','[]',TRUE),(51,NULL,'Legacy','/legacy','','[]','[]',TRUE)");
        db.update(
                "INSERT INTO product_sku(sku_id,spu_id,specs,price,price_fen,available_stock)"
                    + " VALUES(32,31,'{\"Color\":\"red\"}',1.23,123,20),(33,31,'{\"Color\":\"blue\"}',2.01,201,20),(42,41,'{}',3.21,321,20),(52,51,'{}',0.07,NULL,20)");
        when(access.require("Bearer one")).thenReturn("1001");
        when(access.require("Bearer two")).thenReturn("1002");
        when(access.require(isNull()))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        when(access.require("Bearer forbidden"))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private Change add(String spu, String sku, int quantity, Delivery delivery) {
        return new Change(Action.ADD, spu, sku, null, quantity, delivery);
    }

    private Change set(String item, int quantity, Delivery delivery) {
        return new Change(Action.SET, null, null, item, quantity, delivery);
    }

    private Changed add(String key, int quantity) {
        return cart.change("1001", key, add("31", "32", quantity, Delivery.EXPRESS));
    }

    private void status(int expected, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(expected));
    }

    private ResponseEntity<JsonNode> request(
            HttpMethod method, String endpoint, Object body, String token, String key) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        if (key != null) headers.set("Idempotency-Key", key);
        return http.exchange(
                BASE + endpoint, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private Map<String, Object> body() {
        return new LinkedHashMap<>(
                Map.of(
                        "action",
                        "ADD",
                        "spuId",
                        "31",
                        "skuId",
                        "32",
                        "quantity",
                        2,
                        "deliveryMethod",
                        "EXPRESS"));
    }

    @Test
    void addMergesQuantitiesPersistsDeliverySelectionAndSnapshotsAndGroupsByRealShopIds() {
        var first = add("a", 2);
        var merged = cart.change("1001", "b", add("31", "32", 3, Delivery.PICKUP));
        assertThat(merged).isEqualTo(new Changed(first.cartItemId(), 5));
        cart.change("1001", "c", add("41", "42", 1, Delivery.LOCAL));
        cart.change("1001", "d", add("51", "52", 2, Delivery.EXPRESS));
        var info = cart.info("1001");
        assertThat(info.count()).isEqualTo("8");
        assertThat(info.validCount()).isEqualTo("8");
        assertThat(info.selectedCount()).isEqualTo("8");
        assertThat(info.shops()).extracting(Shop::shopId).containsExactly("77", "88", null);
        var item = info.shops().get(0).items().get(0);
        assertThat(item.specs()).containsEntry("Color", "red");
        assertThat(item.name()).isEqualTo("Product");
        assertThat(item.deliveryMethod()).isEqualTo(Delivery.PICKUP);
        assertThat(item.selected()).isTrue();
        assertThat(item.subtotalFen()).isEqualTo("615");
        assertThat(cart.quote("1001").originalAmountFen()).isEqualTo("950");
        assertThat(cart.quote("1001").pricingBasis()).isEqualTo("ORIGINAL_PRICE");
        cart.select("1001", List.of(first.cartItemId()), false, false);
        assertThat(cart.info("1001").selectedCount()).isEqualTo("3");
        assertThat(cart.quote("1001").originalAmountFen()).isEqualTo("335");
        assertThat(cart.info("1002").shops()).isEmpty();
    }

    @Test
    void addRetriesRemainHistoricalAfterSetClearAndProductDeletionAndDifferingPayloadConflicts() {
        var input = add("31", "32", 2, Delivery.EXPRESS);
        var first = cart.change("1001", "retry", input);
        cart.change("1001", null, set(first.cartItemId(), 5, Delivery.LOCAL));
        assertThat(cart.change("1001", "retry", input)).isEqualTo(first);
        assertThat(cart.count("1001").count()).isEqualTo("5");
        status(409, () -> cart.change("1001", "retry", add("31", "32", 3, Delivery.EXPRESS)));
        cart.clear("1001");
        db.update("DELETE FROM product_sku WHERE spu_id=31");
        db.update("DELETE FROM product_spu WHERE spu_id=31");
        assertThat(cart.change("1001", "retry", input)).isEqualTo(first);
        assertThat(cart.count("1001").count()).isEqualTo("0");
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_member_cart_request", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void mergeStockPositiveQuantitySetAndIntegerBoundsNeverMutateOnFailure() {
        var first = add("a", 12);
        status(409, () -> add("b", 9));
        status(400, () -> add("z", 0));
        status(400, () -> add("negative", -1));
        status(400, () -> add(null, 1));
        status(400, () -> add("bad key", 1));
        status(409, () -> cart.change("1001", null, set(first.cartItemId(), 21, Delivery.PICKUP)));
        status(400, () -> cart.change("1001", null, set(first.cartItemId(), 0, Delivery.PICKUP)));
        assertThat(cart.count("1001").count()).isEqualTo("12");
        cart.change("1001", null, set(first.cartItemId(), 1, Delivery.LOCAL));
        assertThat(cart.count("1001").count()).isEqualTo("1");
        db.update("UPDATE product_sku SET available_stock=2147483647 WHERE sku_id=32");
        cart.change("1001", null, set(first.cartItemId(), Integer.MAX_VALUE, Delivery.PICKUP));
        status(409, () -> add("overflow", 1));
        assertThat(cart.count("1001").count()).isEqualTo("2147483647");
    }

    @Test
    void realtimePricesStockPublicationAndDeletedSkuDriveInvalidListsAndStrictQuote() {
        var first = add("a", 2);
        db.update(
                "UPDATE product_sku SET price=5.67,price_fen=567,specs=\'{\"Color\":\"crimson\"}\'"
                        + " WHERE sku_id=32");
        db.update("UPDATE product_spu SET name=\'Renamed\',main_image=\'/new\' WHERE spu_id=31");
        var current = cart.info("1001").shops().get(0).items().get(0);
        assertThat(current.name()).isEqualTo("Renamed");
        assertThat(current.mainImage()).isEqualTo("/new");
        assertThat(current.specs()).containsEntry("Color", "crimson");
        assertThat(cart.quote("1001").originalAmountFen()).isEqualTo("1134");
        db.update("UPDATE product_sku SET available_stock=1 WHERE sku_id=32");
        var item = cart.expired("1001").items().get(0);
        assertThat(item.invalidReason()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(item.subtotalFen()).isNull();
        assertThat(cart.count("1001")).isEqualTo(new Count("2", "0"));
        status(409, () -> cart.quote("1001"));
        cart.select("1001", null, true, false);
        assertThat(cart.quote("1001").originalAmountFen()).isEqualTo("0");
        status(409, () -> cart.select("1001", null, true, true));
        assertThat(cart.info("1001").selectedCount()).isEqualTo("0");
        db.update("UPDATE product_sku SET available_stock=20 WHERE sku_id=32");
        db.update("UPDATE product_spu SET published=FALSE WHERE spu_id=31");
        assertThat(cart.expired("1001").items().get(0).invalidReason()).isEqualTo("UNPUBLISHED");
        status(409, () -> add("unpublished", 1));
        db.update("DELETE FROM product_sku WHERE sku_id=32");
        assertThat(cart.expired("1001").items().get(0).invalidReason()).isEqualTo("SKU_MISSING");
        assertThat(cart.expired("1001").items().get(0).name()).isEqualTo("Product");
        assertThat(cart.expired("1001").items().get(0).specs()).containsEntry("Color", "red");
        db.update("DELETE FROM product_sku WHERE spu_id=31");
        db.update("DELETE FROM product_spu WHERE spu_id=31");
        assertThat(cart.expired("1001").items().get(0).invalidReason())
                .isEqualTo("PRODUCT_MISSING");
        cart.delete("1001", List.of(first.cartItemId()));
        assertThat(cart.expired("1001").items()).isEmpty();
    }

    @Test
    void productSkuAssociationNeverAcceptsOrQuotesAnotherProductsSku() {
        status(409, () -> cart.change("1001", "wrong", add("31", "42", 1, Delivery.EXPRESS)));
        add("a", 1);
        db.update("UPDATE product_sku SET spu_id=41 WHERE sku_id=32");
        assertThat(cart.expired("1001").items().get(0).invalidReason()).isEqualTo("SKU_MISMATCH");
        status(409, () -> cart.quote("1001"));
    }

    @Test
    void legacyYuanUsesExactCentsAndAmountsCanExceedSignedLong() {
        cart.change("1001", "legacy", add("51", "52", 2, Delivery.LOCAL));
        assertThat(cart.quote("1001").originalAmountFen()).isEqualTo("14");
        db.update("UPDATE product_sku SET price=0,price_fen=NULL WHERE sku_id=52");
        assertThat(cart.expired("1001").items().get(0).invalidReason())
                .isEqualTo("PRICE_UNAVAILABLE");
        status(409, () -> cart.quote("1001"));
        cart.clear("1001");
        db.update(
                "UPDATE product_sku SET"
                    + " price=92233720368547758.07,price_fen=9223372036854775807,available_stock=2147483647"
                    + " WHERE sku_id IN(32,33)");
        cart.change("1001", "large1", add("31", "32", Integer.MAX_VALUE, Delivery.PICKUP));
        cart.change("1001", "large2", add("31", "33", Integer.MAX_VALUE, Delivery.PICKUP));
        assertThat(cart.quote("1001").originalAmountFen())
                .isEqualTo(
                        new java.math.BigInteger("9223372036854775807")
                                .multiply(java.math.BigInteger.valueOf(Integer.MAX_VALUE))
                                .multiply(java.math.BigInteger.TWO)
                                .toString());
        assertThat(cart.count("1001").count()).isEqualTo("4294967294");
    }

    @Test
    void legacyFractionalCentsBecomeUnavailableInsteadOfBeingRounded() {
        cart.change("1001", "legacy", add("51", "52", 1, Delivery.EXPRESS));
        db.execute("ALTER TABLE product_sku MODIFY price DECIMAL(22,5) NOT NULL");
        try {
            db.update("UPDATE product_sku SET price=0.071 WHERE sku_id=52");
            assertThat(cart.expired("1001").items().get(0).invalidReason())
                    .isEqualTo("PRICE_UNAVAILABLE");
            status(409, () -> cart.quote("1001"));
            status(
                    409,
                    () -> cart.change("1001", "bad-price", add("51", "52", 1, Delivery.EXPRESS)));
        } finally {
            db.update("UPDATE product_sku SET price=0.07 WHERE sku_id=52");
            db.execute("ALTER TABLE product_sku MODIFY price DECIMAL(19,2) NOT NULL");
        }
    }

    @Test
    void bulkOwnershipAndSelectionFailuresAreAtomicAndClearOnlyAffectsCurrentMember() {
        var own = add("a", 1);
        var other = cart.change("1002", "a", add("31", "32", 1, Delivery.EXPRESS));
        status(404, () -> cart.delete("1001", List.of(own.cartItemId(), other.cartItemId())));
        status(
                404,
                () ->
                        cart.select(
                                "1001",
                                List.of(own.cartItemId(), other.cartItemId()),
                                false,
                                false));
        status(404, () -> cart.change("1001", null, set(other.cartItemId(), 1, Delivery.PICKUP)));
        status(400, () -> cart.delete("1001", List.of(own.cartItemId(), own.cartItemId())));
        assertThat(cart.count("1001").count()).isEqualTo("1");
        assertThat(cart.info("1001").selectedCount()).isEqualTo("1");
        cart.clear("1001");
        assertThat(cart.count("1002").count()).isEqualTo("1");
    }

    @Test
    void receiptFailureRollsBackInsertionAndExistingQuantityDeliverySnapshots() {
        db.execute(
                "ALTER TABLE product_member_cart_request ADD CONSTRAINT reject_cart_receipt"
                        + " CHECK(request_key <> 'reject')");
        try {
            assertThatThrownBy(() -> add("reject", 2)).isInstanceOf(DataAccessException.class);
            assertThat(cart.count("1001").count()).isEqualTo("0");
            var first = add("ok", 2);
            assertThatThrownBy(
                            () ->
                                    cart.change(
                                            "1001", "reject", add("31", "32", 3, Delivery.PICKUP)))
                    .isInstanceOf(DataAccessException.class);
            assertThat(cart.count("1001").count()).isEqualTo("2");
            assertThat(cart.info("1001").shops().get(0).items().get(0).deliveryMethod())
                    .isEqualTo(Delivery.EXPRESS);
            assertThat(cart.change("1001", "ok", add("31", "32", 2, Delivery.EXPRESS)))
                    .isEqualTo(first);
        } finally {
            db.execute("ALTER TABLE product_member_cart_request DROP CHECK reject_cart_receipt");
        }
    }

    @Test
    void concurrentAddsMergeWithoutLostUpdatesAndSameKeyExecutesOnlyOnce() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (boolean same : List.of(false, true)) {
                cart.clear("1001");
                db.update("DELETE FROM product_member_cart_request");
                var start = new CountDownLatch(1);
                var a =
                        pool.submit(
                                () -> {
                                    start.await();
                                    return add("parallel-a", 2);
                                });
                var b =
                        pool.submit(
                                () -> {
                                    start.await();
                                    return add(same ? "parallel-a" : "parallel-b", 2);
                                });
                start.countDown();
                var first = a.get(15, TimeUnit.SECONDS);
                var second = b.get(15, TimeUnit.SECONDS);
                assertThat(first.cartItemId()).isEqualTo(second.cartItemId());
                assertThat(cart.count("1001").count()).isEqualTo(same ? "2" : "4");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void waitingForCatalogLockSeesCommittedStockAfterEarlierIdempotencyRead() throws Exception {
        var template =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var readReceipt = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        doAnswer(
                        call -> {
                            Object result = call.callRealMethod();
                            readReceipt.countDown();
                            return result;
                        })
                .when(db)
                .queryForList(
                        startsWith("SELECT request_payload,response_json"),
                        eq("1001"),
                        eq("waited"));
        try {
            var writer =
                    pool.submit(
                            () ->
                                    template.execute(
                                            status -> {
                                                catalogs.acquire("0");
                                                db.update(
                                                        "UPDATE product_sku SET"
                                                            + " available_stock=1,price_fen=500,price=5"
                                                            + " WHERE sku_id=32");
                                                locked.countDown();
                                                try {
                                                    if (!release.await(10, TimeUnit.SECONDS))
                                                        throw new IllegalStateException(
                                                                "Release timed out");
                                                } catch (InterruptedException e) {
                                                    Thread.currentThread().interrupt();
                                                    throw new IllegalStateException(e);
                                                }
                                                return null;
                                            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var adding =
                    pool.submit(
                            () -> {
                                status(409, () -> add("waited", 2));
                                return null;
                            });
            // Force the receipt read before the catalog writer commits its new inventory.
            assertThat(readReceipt.await(10, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            adding.get(10, TimeUnit.SECONDS);
            assertThat(cart.count("1001").count()).isEqualTo("0");
            add("after", 1);
            assertThat(cart.quote("1001").originalAmountFen()).isEqualTo("500");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void waitingForMerchantShopLockRefreshesProductPublicationBeforeAdd() throws Exception {
        var template =
                new org.springframework.transaction.support.TransactionTemplate(transactions);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var productRead = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        doAnswer(
                        call -> {
                            Object result = call.callRealMethod();
                            productRead.countDown();
                            return result;
                        })
                .when(db)
                .queryForList(startsWith("SELECT p.*,s.sku_id"), eq("32"), eq("31"));
        try {
            var disabling =
                    pool.submit(
                            () ->
                                    template.execute(
                                            status -> {
                                                catalogs.acquire("77");
                                                db.update(
                                                        "UPDATE product_spu SET published=FALSE"
                                                                + " WHERE spu_id=31");
                                                locked.countDown();
                                                try {
                                                    if (!release.await(10, TimeUnit.SECONDS))
                                                        throw new IllegalStateException(
                                                                "Release timed out");
                                                } catch (InterruptedException e) {
                                                    Thread.currentThread().interrupt();
                                                    throw new IllegalStateException(e);
                                                }
                                                return null;
                                            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var adding =
                    pool.submit(
                            () -> {
                                status(409, () -> add("waited-shop", 1));
                                return null;
                            });
            // ADD sees the last committed product before waiting for category invalidation's shop
            // lock.
            assertThat(productRead.await(10, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            disabling.get(10, TimeUnit.SECONDS);
            adding.get(10, TimeUnit.SECONDS);
            assertThat(cart.count("1001").count()).isEqualTo("0");
            assertThat(
                            db.queryForObject(
                                    "SELECT COUNT(*) FROM product_member_cart_request",
                                    Integer.class))
                    .isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private List<String> largeCart(int size) {
        var skus = new ArrayList<Object[]>();
        var items = new ArrayList<Object[]>();
        for (int index = 0; index < size; index++) {
            long sku = 80000L + index;
            skus.add(new Object[] {sku});
            items.add(new Object[] {sku});
        }
        db.batchUpdate(
                "INSERT INTO product_sku(sku_id,spu_id,specs,price,price_fen,available_stock)"
                        + " VALUES(?,31,'{}',1,100,20)",
                skus);
        db.batchUpdate(
                "INSERT INTO"
                    + " product_member_cart_item(member_id,spu_id,sku_id,shop_id,name_snapshot,main_image_snapshot,specs_snapshot,quantity,delivery_method)"
                    + " VALUES(1001,31,?,77,'Snapshot','/snapshot','{}',2,'EXPRESS')",
                items);
        return db.queryForList(
                "SELECT cart_item_id FROM product_member_cart_item WHERE member_id=1001 ORDER BY"
                        + " cart_item_id",
                String.class);
    }

    private List<org.mockito.invocation.Invocation> reads() {
        return mockingDetails(db).getInvocations().stream()
                .filter(
                        call ->
                                call.getMethod().getName().equals("queryForList")
                                        && call.getArguments().length > 0
                                        && call.getArguments()[0] instanceof String)
                .toList();
    }

    private List<org.mockito.invocation.Invocation> itemMutations() {
        return mockingDetails(db).getInvocations().stream()
                .filter(
                        call ->
                                call.getMethod().getName().equals("update")
                                        && call.getMethod().isVarArgs()
                                        && call.getArguments().length > 0
                                        && call.getArguments()[0] instanceof String
                                        && (call.getArgument(0, String.class)
                                                        .startsWith(
                                                                "UPDATE product_member_cart_item")
                                                || call.getArgument(0, String.class)
                                                        .startsWith(
                                                                "DELETE FROM"
                                                                    + " product_member_cart_item")))
                .toList();
    }

    @Test
    void thousandItemReadsUseBoundedQueriesAndCountsSkipSpecificationDeserialization() {
        var ids = largeCart(1001);
        db.update("DELETE FROM product_sku WHERE sku_id=80000");
        db.update("UPDATE product_sku SET spu_id=41 WHERE sku_id=80001");
        db.update("UPDATE product_sku SET available_stock=0 WHERE sku_id=80002");
        db.update("UPDATE product_sku SET price=0,price_fen=NULL WHERE sku_id=80003");
        db.update("UPDATE product_member_cart_item SET spu_id=999999 WHERE sku_id=80004");
        clearInvocations(db);
        var info = cart.info("1001");
        assertThat(reads()).hasSizeLessThanOrEqualTo(2);
        assertThat(info.count()).isEqualTo("2002");
        assertThat(info.validCount()).isEqualTo("1992");
        var rows = info.shops().stream().flatMap(shop -> shop.items().stream()).toList();
        assertThat(rows).hasSize(1001);
        assertThat(rows.stream().filter(item -> !item.valid()).map(Item::invalidReason))
                .containsExactly(
                        "SKU_MISSING",
                        "SKU_MISMATCH",
                        "INSUFFICIENT_STOCK",
                        "PRICE_UNAVAILABLE",
                        "PRODUCT_MISSING");
        assertThat(rows.get(0).name()).isEqualTo("Snapshot");
        assertThat(rows.get(1).unitPriceFen()).isNull();
        // Invalid JSON value shapes remain display errors, but badge counts need no JSON decoding.
        db.update(
                "UPDATE product_member_cart_item SET specs_snapshot='{\"bad\":[]}' WHERE"
                        + " cart_item_id=?",
                ids.get(0));
        clearInvocations(db);
        assertThat(cart.count("1001")).isEqualTo(new Count("2002", "1992"));
        assertThat(reads()).hasSizeLessThanOrEqualTo(2);
        assertThat(reads())
                .allSatisfy(
                        call ->
                                assertThat(call.getArgument(0, String.class))
                                        .doesNotContain("specs", "name_snapshot", "main_image"));
    }

    @Test
    void thousandItemBatchSelectionAndDeletionValidateAllOwnershipBeforeBoundedMutations() {
        var ids = largeCart(1001);
        var other = cart.change("1002", "other", add("41", "42", 1, Delivery.EXPRESS));
        var foreignLast = new ArrayList<>(ids);
        foreignLast.add(other.cartItemId());
        clearInvocations(db);
        status(404, () -> cart.select("1001", foreignLast, false, false));
        assertThat(reads()).hasSizeLessThanOrEqualTo(3);
        assertThat(itemMutations()).isEmpty();
        assertThat(cart.info("1001").selectedCount()).isEqualTo("2002");
        clearInvocations(db);
        status(404, () -> cart.delete("1001", foreignLast));
        assertThat(reads()).hasSizeLessThanOrEqualTo(3);
        assertThat(itemMutations()).isEmpty();
        var duplicateLast = new ArrayList<>(ids);
        duplicateLast.add(ids.get(0));
        clearInvocations(db);
        status(400, () -> cart.delete("1001", duplicateLast));
        assertThat(reads()).isEmpty();
        assertThat(itemMutations()).isEmpty();
        clearInvocations(db);
        var quote = cart.select("1001", ids, false, false);
        assertThat(quote.selectedCount()).isEqualTo("0");
        assertThat(reads()).hasSizeLessThanOrEqualTo(5);
        assertThat(itemMutations()).hasSizeLessThanOrEqualTo(3);
        assertThat(reads())
                .allSatisfy(
                        call -> assertThat(call.getArguments().length).isLessThanOrEqualTo(502));
        assertThat(itemMutations())
                .allSatisfy(
                        call -> assertThat(call.getArguments().length).isLessThanOrEqualTo(503));
        // A quote failure after the final update batch must roll back every earlier batch.
        db.update("UPDATE product_sku SET available_stock=0 WHERE sku_id=81000");
        status(409, () -> cart.select("1001", ids, false, true));
        assertThat(cart.info("1001").selectedCount()).isEqualTo("0");
        db.update("UPDATE product_sku SET available_stock=20 WHERE sku_id=81000");
        clearInvocations(db);
        cart.delete("1001", ids);
        assertThat(reads()).hasSizeLessThanOrEqualTo(3);
        assertThat(itemMutations()).hasSizeLessThanOrEqualTo(3);
        assertThat(cart.count("1001").count()).isEqualTo("0");
        assertThat(cart.count("1002").count()).isEqualTo("1");
    }

    @Test
    void httpEightRoutesRejectForgedIdentityWrongTypesUnknownAndRepeatedJson() {
        for (String token : Arrays.asList(null, "forbidden"))
            assertThat(request(HttpMethod.GET, "/info", null, token, null).getStatusCode())
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
        var result = request(HttpMethod.POST, "/change_item", body(), "one", "http-add");
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        String item = result.getBody().path("cartItemId").asText();
        assertThat(
                        request(HttpMethod.GET, "/info", null, "one", null)
                                .getHeaders()
                                .getCacheControl())
                .isEqualTo("no-store");
        assertThat(request(HttpMethod.POST, "/change_item", body(), "one", "http-add").getBody())
                .isEqualTo(result.getBody());
        assertThat(
                        request(HttpMethod.GET, "/info", null, "one", null)
                                .getBody()
                                .at("/shops/0/items/0/cartItemId")
                                .asText())
                .isEqualTo(item);
        assertThat(
                        request(HttpMethod.GET, "/prod_count", null, "one", null)
                                .getBody()
                                .path("count")
                                .asText())
                .isEqualTo("2");
        assertThat(
                        request(HttpMethod.GET, "/expiry_prod_list", null, "one", null)
                                .getBody()
                                .path("items")
                                .isEmpty())
                .isTrue();
        assertThat(
                        request(HttpMethod.GET, "/amount_info", null, "one", null)
                                .getBody()
                                .path("originalAmountFen")
                                .asText())
                .isEqualTo("246");
        assertThat(
                        request(
                                        HttpMethod.POST,
                                        "/chek_items",
                                        Map.of("cartItemIds", List.of(item), "selected", false),
                                        "one",
                                        null)
                                .getBody()
                                .path("originalAmountFen")
                                .asText())
                .isEqualTo("0");
        assertThat(
                        request(
                                        HttpMethod.DELETE,
                                        "/delete_item",
                                        Map.of("cartItemIds", List.of(item)),
                                        "two",
                                        null)
                                .getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(
                        request(
                                        HttpMethod.DELETE,
                                        "/delete_item",
                                        Map.of("cartItemIds", List.of(item)),
                                        "one",
                                        null)
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(request(HttpMethod.DELETE, "/delete_all", null, "one", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        for (String field :
                List.of("memberId", "shopId", "priceFen", "selected", "cartItemId", "unknown")) {
            var b = body();
            b.put(field, "1");
            assertThat(request(HttpMethod.POST, "/change_item", b, "one", "bad").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (Object quantity : List.of("2", true, 2.5, 2147483648L, 0, -1)) {
            var b = body();
            b.put("quantity", quantity);
            assertThat(request(HttpMethod.POST, "/change_item", b, "one", "bad").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (String field : List.of("deliveryMethod", "skuId", "spuId", "action")) {
            var b = body();
            b.remove(field);
            assertThat(request(HttpMethod.POST, "/change_item", b, "one", "bad").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(request(HttpMethod.POST, "/change_item", body(), "one", null).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        for (String path :
                List.of(
                        "/info?memberId=1002",
                        "/prod_count?x=1&x=2",
                        "/amount_info?x=1",
                        "/expiry_prod_list?x=1"))
            assertThat(request(HttpMethod.GET, path, null, "one", null).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        for (String raw : List.of("{\"action\":\"ADD\",\"action\":\"SET\"}", "{} {}", "[]", "null"))
            assertThat(request(HttpMethod.POST, "/change_item", raw, "one", "bad").getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(
                                        HttpMethod.POST,
                                        "/chek_items",
                                        Map.of(
                                                "all",
                                                true,
                                                "cartItemIds",
                                                List.of(item),
                                                "selected",
                                                true),
                                        "one",
                                        null)
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        request(
                                        HttpMethod.POST,
                                        "/chek_items",
                                        Map.of("all", true, "selected", "true"),
                                        "one",
                                        null)
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(request(HttpMethod.DELETE, "/delete_all", Map.of(), "one", null).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
