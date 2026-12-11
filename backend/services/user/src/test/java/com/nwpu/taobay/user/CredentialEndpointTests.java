package com.nwpu.taobay.user;

import com.nwpu.taobay.user.account.MemberAccounts;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "login.service-token=independent-login-service-test-token-32chars")
class CredentialEndpointTests {
    private static final String PHONE = "13800000053";
    @Autowired TestRestTemplate http;
    @Autowired MemberAccounts accounts;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void prepare() {
        clear();
        accounts.create(10053L, PHONE, "Member123!", "WEB");
    }

    @AfterEach
    void clear() { jdbc.update("DELETE FROM member_account WHERE phone = ?", PHONE); }

    @Test
    void authenticatesCallerAndOnlyReturnsActiveMembershipSnapshot() {
        var request = Map.of("phone", PHONE, "password", "Member123!");
        assertThat(http.postForEntity("/internal/member-credentials/verify", request, String.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        var response = verify(PHONE, "Member123!");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getBody()).contains("VALID", "\"memberId\":\"10053\"", "ORDINARY", "\"points\":\"0\"")
                .doesNotContain("Member123!", "$2a$", "password_hash");
        assertThat(verify(PHONE, "Wrong123!").getBody()).contains("\"status\":\"INVALID\"", "\"member\":null");
        assertThat(verify("13800000054", "Member123!").getBody()).contains("UNREGISTERED");
        jdbc.update("UPDATE member_account SET status = 'DISABLED' WHERE id = 10053");
        assertThat(verify(PHONE, "Member123!").getBody()).contains("\"status\":\"INVALID\"", "\"member\":null");
    }

    private ResponseEntity<String> verify(String phone, String password) {
        var headers = new HttpHeaders();
        headers.set("X-Login-Service-Token", "independent-login-service-test-token-32chars");
        return http.exchange("/internal/member-credentials/verify", HttpMethod.POST,
                new HttpEntity<>(Map.of("phone", phone, "password", password), headers), String.class);
    }
}
