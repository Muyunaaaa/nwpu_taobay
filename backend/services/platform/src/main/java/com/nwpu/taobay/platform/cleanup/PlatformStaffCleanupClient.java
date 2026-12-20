package com.nwpu.taobay.platform.cleanup;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/** Only acknowledges a committed cleanup; every other outcome retains the durable event. */
@Component
@Profile("platform-db")
public class PlatformStaffCleanupClient {
    private final RestClient http;
    private final String secret;

    public PlatformStaffCleanupClient(
            RestClient.Builder builder,
            @Value("${platform.rbac-url}") String url,
            @Value("${login.service-token:}") String secret) {
        var requests =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.http = builder.baseUrl(url).requestFactory(requests).build();
        this.secret = secret;
    }

    public boolean clean(String staffId, String operatorId) {
        if (secret.length() < 32) return false;
        try {
            var response =
                    http.post()
                            .uri("/internal/platform-staff/cleanup")
                            .header("X-Login-Service-Token", secret)
                            .body(Map.of("staffId", staffId, "operatorId", operatorId))
                            .retrieve()
                            .toEntity(JsonNode.class);
            var body = response.getBody();
            return response.getStatusCode().value() == 200
                    && body != null
                    && body.path("cleaned").isBoolean()
                    && body.path("cleaned").booleanValue();
        } catch (RestClientException failure) {
            return false;
        }
    }
}
