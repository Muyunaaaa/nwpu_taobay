package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;

import com.nwpu.taobay.product.stock.SkuStockLocks;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import javax.sql.DataSource;

@ActiveProfiles("product-db")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:mysql:8.4:///sku_stock_lock_migration_test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.flyway.target=13",
        "product.stock-expiry-enabled=false"
})
class SkuStockLockMigrationTests {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate db;
    @Autowired SkuStockLocks locks;

    @Test
    void migrationPreservesLegacyStockAndEnforcesInventoryBounds() {
        db.update("""
                INSERT INTO product_spu(spu_id,name,description,detail_images,thumbnails,published)
                VALUES(11,'legacy','','[]','[]',TRUE)
                """);
        db.update("INSERT INTO product_sku(sku_id,spu_id,specs,price,available_stock)"
                + " VALUES(101,11,'{}',9.99,4)");
        var flyway = Flyway.configure().dataSource(dataSource).target("14").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(db.queryForMap("SELECT available_stock,locked_stock FROM product_sku"))
                .containsEntry("available_stock", 4).containsEntry("locked_stock", 0);
        for (int invalid : List.of(-1, Integer.MAX_VALUE))
            assertThatThrownBy(() -> db.update("UPDATE product_sku SET locked_stock=?", invalid))
                    .isInstanceOf(DataAccessException.class);
        locks.reserve("LEGACY", "1", List.of(new SkuStockLocks.Item("11", "101", 1)));
        locks.confirm("LEGACY");
        assertThat(db.queryForObject("SELECT total_stock FROM product_spu", Long.class)).isNull();
        assertThat(db.queryForMap("SELECT available_stock,locked_stock FROM product_sku"))
                .containsEntry("available_stock", 3).containsEntry("locked_stock", 0);
    }
}
