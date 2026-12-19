package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;

@ActiveProfiles("product-db")
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_cart_migration_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test",
            "spring.flyway.target=11"
        })
class ProductCartMigrationTests {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate db;

    @Test
    void upgradesPublicationDatabaseAndRetainsCartAndReceiptsAfterSkuDeletion() {
        db.update(
                "INSERT INTO"
                        + " product_spu(spu_id,name,description,detail_images,thumbnails,published)"
                        + " VALUES(111,'Existing','Old detail','[]','[]',TRUE)");
        db.update(
                "INSERT INTO product_sku(sku_id,spu_id,specs,price,available_stock)"
                        + " VALUES(112,111,'{}',12.34,8)");
        var flyway = Flyway.configure().dataSource(dataSource).target("12").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(
                        db.queryForObject(
                                "SELECT price FROM product_sku WHERE sku_id=112",
                                java.math.BigDecimal.class))
                .isEqualByComparingTo("12.34");
        db.update(
                "INSERT INTO"
                    + " product_member_cart_item(member_id,spu_id,sku_id,name_snapshot,specs_snapshot,quantity,delivery_method)"
                    + " VALUES(1,111,112,'Existing','{}',2,'EXPRESS')");
        long id =
                db.queryForObject(
                        "SELECT cart_item_id FROM product_member_cart_item WHERE member_id=1",
                        Long.class);
        assertThat(
                        db.queryForObject(
                                "SELECT selected FROM product_member_cart_item WHERE"
                                        + " cart_item_id=?",
                                Boolean.class,
                                id))
                .isTrue();
        for (String change :
                java.util.List.of(
                        "quantity=0",
                        "selected=2",
                        "quantity=-1",
                        "delivery_method='OTHER'",
                        "specs_snapshot='[]'",
                        "shop_id=0"))
            assertThatThrownBy(
                            () ->
                                    db.update(
                                            "UPDATE product_member_cart_item SET "
                                                    + change
                                                    + " WHERE cart_item_id=?",
                                            id))
                    .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "INSERT INTO"
                                            + " product_member_cart_item(member_id,spu_id,sku_id,name_snapshot,specs_snapshot,quantity,delivery_method)"
                                            + " VALUES(1,111,112,'Duplicate','{}',1,'LOCAL')"))
                .isInstanceOf(DataAccessException.class);
        db.update(
                "INSERT INTO"
                    + " product_member_cart_request(member_id,request_key,request_payload,response_json)"
                    + " VALUES(1,'receipt','{}',JSON_OBJECT('cartItemId',?,'quantity',2))",
                Long.toString(id));
        db.update("DELETE FROM product_sku WHERE sku_id=112");
        db.update("DELETE FROM product_spu WHERE spu_id=111");
        assertThat(
                        db.queryForObject(
                                "SELECT name_snapshot FROM product_member_cart_item WHERE"
                                        + " cart_item_id=?",
                                String.class,
                                id))
                .isEqualTo("Existing");
        db.update("DELETE FROM product_member_cart_item WHERE cart_item_id=?", id);
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_member_cart_request", Long.class))
                .isEqualTo(1);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }
}
