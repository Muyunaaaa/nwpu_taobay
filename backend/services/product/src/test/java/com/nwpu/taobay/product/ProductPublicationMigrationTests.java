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
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_publication_migration_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test",
            "spring.flyway.target=9"
        })
class ProductPublicationMigrationTests {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate db;

    @Test
    void upgradesPopulatedV9WithoutInventingLegacyPublicationDataOrChangingYuanPrices() {
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,name,description,detail_images,thumbnails,published)"
                    + " VALUES(111,'Legacy','Old detail','[]','[]',TRUE)");
        db.update(
                "INSERT INTO product_sku(sku_id,spu_id,specs,price,available_stock)"
                    + " VALUES(112,111,'{}',12.34,8)");
        db.update(
                "INSERT INTO product_platform_attr(attr_id,name,attr_type,values_json)"
                    + " VALUES(113,'Legacy sales',0,'[]')");

        var result = Flyway.configure().dataSource(dataSource).target("11").load().migrate();
        assertThat(result.migrationsExecuted).isEqualTo(2);
        var spu = db.queryForMap("SELECT * FROM product_spu WHERE spu_id=111");
        assertThat(spu.get("name")).isEqualTo("Legacy");
        assertThat(spu.get("shop_id")).isNull();
        for (String column :
                java.util.List.of(
                        "selling_points",
                        "brand_id",
                        "sort_order",
                        "total_stock",
                        "basic_attributes",
                        "sales_attributes",
                        "created_at",
                        "updated_at")) assertThat(spu.get(column)).as(column).isNull();
        var sku = db.queryForMap("SELECT * FROM product_sku WHERE sku_id=112");
        assertThat((java.math.BigDecimal) sku.get("price")).isEqualByComparingTo("12.34");
        assertThat(sku.get("price_fen")).isNull();
        assertThat(sku.get("market_price_fen")).isNull();
        assertThat(
                        db.queryForObject(
                                "SELECT required_flag FROM product_platform_attr WHERE attr_id=113",
                                Boolean.class))
                .isFalse();
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "UPDATE product_platform_attr SET required_flag=TRUE WHERE"
                                            + " attr_id=113"))
                .isInstanceOf(DataAccessException.class);
        assertThat(
                        Flyway.configure()
                                .dataSource(dataSource)
                                .target("11")
                                .load()
                                .migrate()
                                .migrationsExecuted)
                .isZero();
    }
}
