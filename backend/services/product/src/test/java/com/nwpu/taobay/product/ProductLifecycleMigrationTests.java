package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;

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
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_lifecycle_migration_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test",
            "spring.flyway.target=12"
        })
class ProductLifecycleMigrationTests {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate db;

    @Test
    void upgradesPopulatedV12WithoutInferringViolationsAndEnforcesLifecycleInvariants() {
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,shop_id,name,description,detail_images,thumbnails,published)"
                    + " VALUES(111,77,'Published','Legacy"
                    + " detail','[]','[]',TRUE),(211,NULL,'Unpublished','Legacy"
                    + " detail','[]','[]',FALSE)");
        db.update(
                "INSERT INTO product_sku(sku_id,spu_id,specs,price,available_stock)"
                    + " VALUES(112,111,'{}',12.34,8)");
        db.update(
                "INSERT INTO product_spu_attr_reference(spu_id,attr_id,attr_source)"
                    + " VALUES(111,901,'PLATFORM')");
        db.update(
                "INSERT INTO"
                    + " product_member_cart_item(member_id,spu_id,sku_id,name_snapshot,specs_snapshot,quantity,delivery_method)"
                    + " VALUES(1,111,112,'Published','{}',2,'EXPRESS')");
        db.update(
                "INSERT INTO"
                    + " product_member_cart_request(member_id,request_key,request_payload,response_json)"
                    + " VALUES(1,'receipt','{}','{}')");
        var beforeSku = db.queryForList("SELECT * FROM product_sku");
        var beforeRefs = db.queryForList("SELECT * FROM product_spu_attr_reference");
        var beforeCart = db.queryForList("SELECT * FROM product_member_cart_item");
        var beforeReceipts = db.queryForList("SELECT * FROM product_member_cart_request");
        var flyway = Flyway.configure().dataSource(dataSource).target("13").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        for (long id : List.of(111L, 211L)) {
            assertThat(
                            db.queryForMap(
                                    "SELECT content_revision,moderation_state,application_no FROM"
                                        + " product_spu WHERE spu_id=?",
                                    id))
                    .containsEntry("content_revision", 1L)
                    .containsEntry("moderation_state", "CLEAR")
                    .containsEntry("application_no", 0L);
            assertThat(
                            db.queryForMap(
                                            "SELECT"
                                                + " violation_reason,submitted_revision,application_text,review_decision,review_note,requested_at,reviewed_at"
                                                + " FROM product_spu WHERE spu_id=?",
                                            id)
                                    .values())
                    .containsOnlyNulls();
        }
        assertThat(
                        db.queryForObject(
                                "SELECT published FROM product_spu WHERE spu_id=111",
                                Boolean.class))
                .isTrue();
        assertThat(
                        db.queryForObject(
                                "SELECT published FROM product_spu WHERE spu_id=211",
                                Boolean.class))
                .isFalse();
        assertThat(
                        db.queryForObject(
                                "SELECT shop_id FROM product_spu WHERE spu_id=211", Long.class))
                .isNull();
        assertThat(db.queryForList("SELECT * FROM product_sku")).isEqualTo(beforeSku);
        assertThat(db.queryForList("SELECT * FROM product_spu_attr_reference"))
                .isEqualTo(beforeRefs);
        assertThat(db.queryForList("SELECT * FROM product_member_cart_item")).isEqualTo(beforeCart);
        assertThat(db.queryForList("SELECT * FROM product_member_cart_request"))
                .isEqualTo(beforeReceipts);
        for (String patch :
                List.of(
                        "content_revision=0",
                        "content_revision=-1",
                        "application_no=-1",
                        "moderation_state='OTHER'",
                        "submitted_revision=0",
                        "review_decision='APPROVE'",
                        "moderation_state='BLOCKED',violation_reason='reason'",
                        "moderation_state='BLOCKED',published=FALSE,violation_reason=NULL",
                        "moderation_state='BLOCKED',published=FALSE,violation_reason=' '",
                        "moderation_state='PENDING',published=FALSE,violation_reason='reason'",
                        "moderation_state='PENDING',published=FALSE,violation_reason='reason',application_no=1,submitted_revision=1,application_text='"
                            + " '")) {
            assertThatThrownBy(
                            () ->
                                    db.update(
                                            "UPDATE product_spu SET "
                                                    + patch
                                                    + " WHERE spu_id=111"))
                    .as(patch)
                    .isInstanceOf(DataAccessException.class);
        }
        db.update(
                "UPDATE product_spu SET"
                    + " moderation_state='BLOCKED',published=FALSE,violation_reason='Legacy"
                    + " violation' WHERE spu_id=111");
        db.update(
                "UPDATE product_spu SET"
                    + " moderation_state='PENDING',application_no=1,submitted_revision=1,application_text='Review"
                    + " please' WHERE spu_id=111");
        assertThat(
                        db.queryForMap(
                                "SELECT published,moderation_state FROM product_spu WHERE"
                                    + " spu_id=111"))
                .containsEntry("published", false)
                .containsEntry("moderation_state", "PENDING");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }
}
