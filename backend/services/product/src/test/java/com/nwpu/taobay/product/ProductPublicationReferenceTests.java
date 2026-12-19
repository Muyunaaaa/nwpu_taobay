package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nwpu.taobay.product.attribute.PlatformProductAttributes;
import com.nwpu.taobay.product.attribute.ProductAttributes;
import com.nwpu.taobay.product.brand.ProductBrands;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;

@ActiveProfiles("product-db")
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:tc:mysql:8.4:///product_publication_reference_test",
            "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
            "spring.datasource.username=test",
            "spring.datasource.password=test"
        })
class ProductPublicationReferenceTests {
    private static final ProductActor MERCHANT = new ProductActor("11", "77", "1");
    private static final ProductPlatformActor PLATFORM = new ProductPlatformActor("12", "1");
    @Autowired JdbcTemplate db;
    @Autowired PlatformProductAttributes platformAttributes;
    @Autowired ProductAttributes merchantAttributes;
    @Autowired ProductBrands brands;

    @BeforeEach
    void fixtures() {
        db.update("DELETE FROM product_spu_attr_reference");
        db.update("DELETE FROM product_sku");
        db.update("DELETE FROM product_spu");
        db.update("DELETE FROM product_brand_category");
        db.update("DELETE FROM product_brand");
        db.update("DELETE FROM product_platform_attr_category");
        db.update("DELETE FROM product_platform_attr");
        db.update("DELETE FROM product_shop_attr");
        db.update("DELETE FROM product_catalog_audit");
        db.update(
                "INSERT INTO product_brand(brand_id,name,description,logo,first_letter)"
                    + " VALUES(81,'B','','/b','B')");
        db.update(
                "INSERT INTO product_platform_attr(attr_id,name,attr_type,values_json)"
                    + " VALUES(201,'Color',0,'[]')");
        db.update(
                "INSERT INTO product_shop_attr(attr_id,shop_id,name,description,values_json)"
                    + " VALUES(201,77,'Local color','','[\"red\"]')");
        db.update(
                "INSERT INTO"
                    + " product_spu(spu_id,name,description,detail_images,thumbnails,shop_id,brand_id)"
                    + " VALUES(31,'Product','','[]','[]',77,81)");
    }

    private static void conflict(Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void referencedCatalogCannotBeDeletedAndDenialDoesNotWriteAudit() {
        db.update(
                "INSERT INTO product_spu_attr_reference"
                    + " VALUES(31,201,'PLATFORM'),(31,201,'MERCHANT')");
        conflict(() -> platformAttributes.delete(PLATFORM, "201"));
        conflict(() -> merchantAttributes.delete(MERCHANT, "201"));
        conflict(() -> brands.delete(PLATFORM, "81"));
        assertThat(platformAttributes.get("201").name()).isEqualTo("Color");
        assertThat(merchantAttributes.get(MERCHANT, "201").name()).isEqualTo("Local color");
        assertThat(brands.get("81").name()).isEqualTo("B");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Integer.class))
                .isZero();

        db.update("DELETE FROM product_spu_attr_reference");
        db.update("UPDATE product_spu SET brand_id=NULL WHERE spu_id=31");
        platformAttributes.delete(PLATFORM, "201");
        merchantAttributes.delete(MERCHANT, "201");
        brands.delete(PLATFORM, "81");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_catalog_audit", Integer.class))
                .isEqualTo(3);
    }

    @Test
    void referenceSourceDoesNotBlockIndependentAttributeWithSameId() {
        db.update("INSERT INTO product_spu_attr_reference VALUES(31,201,'PLATFORM')");
        merchantAttributes.delete(MERCHANT, "201");
        conflict(() -> platformAttributes.delete(PLATFORM, "201"));
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM product_platform_attr WHERE attr_id=201",
                                Integer.class))
                .isEqualTo(1);
    }
}
