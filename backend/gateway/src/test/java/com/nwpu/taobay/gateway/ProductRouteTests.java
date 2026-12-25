package com.nwpu.taobay.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProductRouteTests {
    private static HttpServer backend;
    @Autowired TestRestTemplate http;

    @DynamicPropertySource
    static void routeTarget(DynamicPropertyRegistry properties) throws IOException {
        backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        backend.createContext(
                "/",
                exchange -> {
                    String response = exchange.getRequestURI().toString();
                    if (exchange.getRequestHeaders().containsKey("X-Order-Service-Token"))
                        response = "unexpected order service header";
                    if (!exchange.getRequestMethod().equals("GET")) {
                        response =
                                exchange.getRequestMethod()
                                        + "\n"
                                        + response
                                        + "\n"
                                        + exchange.getRequestHeaders().getFirst("Content-Type")
                                        + "\n"
                                        + new String(
                                                exchange.getRequestBody().readAllBytes(),
                                                StandardCharsets.UTF_8);
                    }
                    byte[] body = response.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    try (var out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
        backend.start();
        properties.add("PRODUCT_URL", () -> "http://127.0.0.1:" + backend.getAddress().getPort());
    }

    @AfterAll
    static void stopBackend() {
        if (backend != null) backend.stop(0);
    }

    @Test
    void publicProductRouteStripsOrderServiceHeader() {
        var headers = new org.springframework.http.HttpHeaders();
        headers.set("X-Order-Service-Token", "test-only");
        String path = "/mall4cloud_product/a/sku_stock_lock";
        var response = http.postForEntity(
                path, new org.springframework.http.HttpEntity<>("{}", headers), String.class);
        assertThat(response.getBody()).startsWith("POST\n" + path + "\n");
    }

    @Test
    void preservesProductPathAndQuery() {
        String path = "/mall4cloud_product/probe?sku=42";
        var response = http.getForEntity(path, String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(path);
    }

    @Test
    void preservesDeleteFormBodyWithoutTurningItIntoQueryParameters() throws Exception {
        var client =
                java.net.http.HttpClient.newBuilder()
                        .version(java.net.http.HttpClient.Version.HTTP_1_1)
                        .build();
        String payload = "spuId=42&note=keep%20body";
        String type = "application/x-www-form-urlencoded";
        for (String query : java.util.List.of("", "?spuId=43")) {
            for (boolean streaming : java.util.List.of(false, true)) {
                var body =
                        streaming
                                ? java.net.http.HttpRequest.BodyPublishers.ofInputStream(
                                        () ->
                                                new java.io.ByteArrayInputStream(
                                                        payload.getBytes(StandardCharsets.UTF_8)))
                                : java.net.http.HttpRequest.BodyPublishers.ofString(payload);
                String path = "/mall4cloud_product/admin/spu" + query;
                var request =
                        java.net.http.HttpRequest.newBuilder(
                                        java.net.URI.create(http.getRootUri() + path))
                                .timeout(java.time.Duration.ofSeconds(10))
                                .header("Content-Type", type)
                                .method("DELETE", body)
                                .build();
                var response =
                        client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
                var forwarded = response.body().split("\n", 4);
                assertThat(forwarded).hasSize(4);
                assertThat(forwarded[0]).isEqualTo("DELETE");
                assertThat(forwarded[1]).isEqualTo(path);
                assertThat(
                                org.springframework.http.MediaType.parseMediaType(forwarded[2])
                                        .isCompatibleWith(
                                                org.springframework.http.MediaType
                                                        .APPLICATION_FORM_URLENCODED))
                        .isTrue();
                assertThat(forwarded[3]).isEqualTo(payload);
            }
        }
    }

    @Test
    void forwardsInvalidMediaTypesForProductToAuthenticateBeforeBodyValidation() throws Exception {
        var client =
                java.net.http.HttpClient.newBuilder()
                        .version(java.net.http.HttpClient.Version.HTTP_1_1)
                        .build();
        String path = "/mall4cloud_product/admin/spu?spuId=42";
        for (String media :
                java.util.List.of(
                        "invalid",
                        "application/json; charset=not-a-charset",
                        "application/octet-stream")) {
            var request =
                    java.net.http.HttpRequest.newBuilder(
                                    java.net.URI.create(http.getRootUri() + path))
                            .timeout(java.time.Duration.ofSeconds(10))
                            .header("Content-Type", media)
                            .method(
                                    "DELETE",
                                    java.net.http.HttpRequest.BodyPublishers.ofString("{}"))
                            .build();
            var response = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(media).isEqualTo(200);
            var forwarded = response.body().split("\n", 4);
            assertThat(forwarded[0]).isEqualTo("DELETE");
            assertThat(forwarded[1]).isEqualTo(path);
            assertThat(forwarded[2]).startsWith(media);
            assertThat(forwarded[3]).isEqualTo("{}");
        }
    }
}
