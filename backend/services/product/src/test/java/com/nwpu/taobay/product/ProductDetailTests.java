package com.nwpu.taobay.product;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

import com.fasterxml.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "taobay.product.demo-data=true")
class ProductDetailTests {
    private static final String DETAIL_PATH = "/mall4cloud_product/ua/spu/prod_info";

    @Autowired TestRestTemplate http;

    @Test
    void returnsPublishedProductWithImageAndSkuDetailsToGuest() {
        var response = http.getForEntity(DETAIL_PATH + "?spuId=1001", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.path("spuId").asText()).isEqualTo("1001");
        assertThat(body.path("name").asText()).isEqualTo("Cotton T-shirt");
        assertThat(body.at("/images/main").asText()).endsWith("/main.jpg");
        assertThat(body.at("/skus/0/skuId").asText()).isEqualTo("100101");
        assertThat(body.at("/skus/0/specs/size").asText()).isEqualTo("M");
        assertThat(body.at("/skus/0/price").decimalValue()).isEqualByComparingTo("59.90");
        assertThat(body.at("/skus/0/availableStock").asInt()).isEqualTo(12);
        assertThat(body.at("/skus/1/availableStock").asInt()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?spuId=abc", "?spuId=0", "?spuId=-1"})
    void rejectsInvalidProductIds(String query) {
        var response = http.getForEntity(DETAIL_PATH + query, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void returnsNotFoundForAnUnknownDemoProduct() {
        var response = http.getForEntity(DETAIL_PATH + "?spuId=9999", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
