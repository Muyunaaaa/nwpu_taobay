package com.nwpu.taobay.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.nwpu.taobay.platform.cleanup.PlatformStaffCleanupClient;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

class PlatformStaffCleanupClientTests {
    @Test
    void onlyAcknowledgesStrictSuccessfulResponsesAndSendsActualOperatorAndSecret()
            throws Exception {
        var status = new AtomicInteger(200);
        var response = new AtomicReference<>("{\"cleaned\":true}");
        var body = new AtomicReference<String>();
        var secret = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/internal/platform-staff/cleanup",
                exchange -> {
                    body.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8));
                    secret.set(exchange.getRequestHeaders().getFirst("X-Login-Service-Token"));
                    byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status.get(), bytes.length);
                    try (var stream = exchange.getResponseBody()) {
                        stream.write(bytes);
                    }
                });
        server.start();
        try {
            var client =
                    new PlatformStaffCleanupClient(
                            RestClient.builder(),
                            "http://127.0.0.1:" + server.getAddress().getPort(),
                            "platform-cleanup-client-test-secret-at-least-32");
            assertThat(client.clean("9007199254740993", "7")).isTrue();
            assertThat(body.get())
                    .contains("\"staffId\":\"9007199254740993\"", "\"operatorId\":\"7\"");
            assertThat(secret.get()).isEqualTo("platform-cleanup-client-test-secret-at-least-32");
            for (String malformed :
                    new String[] {
                        "{\"cleaned\":false}", "{\"cleaned\":\"true\"}", "{}", "null", "invalid"
                    }) {
                response.set(malformed);
                assertThat(client.clean("9007199254740993", "7")).isFalse();
            }
            response.set("{\"cleaned\":true}");
            for (int rejected : new int[] {401, 403, 409, 500, 503}) {
                status.set(rejected);
                assertThat(client.clean("9007199254740993", "7")).isFalse();
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void unavailableOrUnconfiguredServiceRetainsPendingEvent() {
        var client =
                new PlatformStaffCleanupClient(
                        RestClient.builder(),
                        "http://127.0.0.1:1",
                        "long-enough-service-secret-for-test-cleanup");
        assertThat(client.clean("1", "7")).isFalse();
        var unconfigured =
                new PlatformStaffCleanupClient(RestClient.builder(), "http://127.0.0.1:1", "");
        assertThat(unconfigured.clean("1", "7")).isFalse();
    }
}
