package com.nwpu.taobay.product;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ActiveProfiles("product-db")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:tc:mysql:8.4:///product_test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.datasource.username=test",
        "spring.datasource.password=test"})
@Sql(scripts = "/product-catalog.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class ProductDatabaseTests {
    private static final String DETAIL_PATH = "/mall4cloud_product/ua/spu/prod_info?spuId={spuId}";

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @Test
    void readsPublishedProductAndBothVariantsFromDatabase() {
        var response = http.getForEntity(DETAIL_PATH, JsonNode.class, 2001);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.path("spuId").asText()).isEqualTo("2001");
        assertThat(body.path("name").asText()).isEqualTo("Database T-shirt");
        assertThat(body.at("/images/details/0").asText()).isEqualTo("/products/2001/details.jpg");
        assertThat(body.path("skus").size()).isEqualTo(2);
        assertThat(body.at("/skus/0/skuId").asText()).isEqualTo("200101");
        assertThat(body.at("/skus/0/specs/size").asText()).isEqualTo("M");
        assertThat(body.at("/skus/0/price").decimalValue()).isEqualByComparingTo("59.90");
        assertThat(body.at("/skus/0/availableStock").numberValue()).isEqualTo(12);
        assertThat(body.at("/skus/1/availableStock").numberValue()).isEqualTo(0);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            UPDATE product_spu SET detail_images = JSON_ARRAY(JSON_OBJECT('url', '/details.jpg')) WHERE spu_id = 2001 | chk_product_spu_detail_image_strings
            UPDATE product_spu SET thumbnails = JSON_ARRAY(42) WHERE spu_id = 2001 | chk_product_spu_thumbnail_strings
            UPDATE product_sku SET specs = JSON_OBJECT('size', JSON_OBJECT('label', 'M')) WHERE sku_id = 200101 | chk_product_sku_spec_strings
            """)
    void rejectsNonStringCatalogJsonValues(String sql, String constraint) {
        assertThatThrownBy(() -> jdbc.update(sql))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining(constraint);
    }

    @ParameterizedTest
    @ValueSource(longs = {2002, 9999})
    void hidesUnpublishedAndMissingProducts(long spuId) {
        var response = http.getForEntity(DETAIL_PATH, String.class, spuId);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
