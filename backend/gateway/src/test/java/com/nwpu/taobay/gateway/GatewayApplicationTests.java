package com.nwpu.taobay.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationTests {
    @Autowired TestRestTemplate http;

    @Test
    void doesNotRoutePrivateRegistrationEndpoints() {
        for (String path : new String[]{"/internal/registration-codes/consume", "/internal/sms/registration", "/internal/member-credentials/verify", "/internal/member-sessions/introspect"}) {
            var response = http.postForEntity(path, java.util.Map.of(), String.class);
            assertThat(response.getStatusCode().value()).isEqualTo(404);
        }
    }

    @Test
    void reportsHealthy() {
        var response = http.getForEntity("/actuator/health", String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"UP\"");
    }
}
