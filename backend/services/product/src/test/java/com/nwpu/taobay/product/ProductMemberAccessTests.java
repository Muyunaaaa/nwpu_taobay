package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.membersecurity.ProductMemberAccess;
import com.nwpu.taobay.product.membersecurity.ProductMemberProfilesClient;

import feign.FeignException;
import feign.Request;
import feign.Response;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

class ProductMemberAccessTests {
    private static final String TOKEN = "a".repeat(32) + "." + "b".repeat(64);
    private static final String HEADER = "Bearer " + TOKEN;
    private final ObjectMapper json = new ObjectMapper();
    private final ProductMemberProfilesClient profiles = mock(ProductMemberProfilesClient.class);
    private final ProductMemberAccess access = new ProductMemberAccess(profiles);

    @Test
    void returnsOnlyTrustedCanonicalMemberIdAndRechecksEveryOperation() throws Exception {
        doReturn(
                        json.readTree(
                                "{\"memberId\":\"9007199254740993\",\"phone\":\"13800000001\",\"membershipLevel\":\"NORMAL\",\"points\":\"0\",\"createdAt\":\"2026-01-01T00:00:00Z\"}"))
                .when(profiles)
                .current(HEADER);
        assertThat(access.require(HEADER)).isEqualTo("9007199254740993");
        assertThat(access.require(HEADER)).isEqualTo("9007199254740993");
        verify(profiles, times(2)).current(HEADER);
        doThrow(httpFailure(401)).when(profiles).current(HEADER);
        status(401, () -> access.require(HEADER));
    }

    @Test
    void rejectsAbsentMalformedAndWrongRealmTokensBeforeCallingUser() {
        for (String authorization :
                new String[] {
                    null,
                    "",
                    "Basic " + TOKEN,
                    "Bearer ",
                    "Bearer merchant-session",
                    "Bearer platform-session",
                    "Bearer " + "A".repeat(32) + "." + "b".repeat(64),
                    HEADER + " ",
                    HEADER + "\n",
                    "Bearer " + "a".repeat(32) + "." + "b".repeat(63)
                }) status(401, () -> access.require(authorization));
        verifyNoInteractions(profiles);
    }

    @Test
    void mapsAccountOrSessionRejectionTo401AndAllDependencyFaultsTo503() {
        for (int httpStatus : new int[] {401, 400, 403, 404, 429, 500, 503}) {
            doThrow(httpFailure(httpStatus)).when(profiles).current(HEADER);
            status(httpStatus == 401 ? 401 : 503, () -> access.require(HEADER));
        }
        doThrow(new IllegalStateException("connection unavailable")).when(profiles).current(HEADER);
        status(503, () -> access.require(HEADER));
    }

    @Test
    void malformedOrCrossRealmSuccessfulResponsesFailClosed() throws Exception {
        for (String body :
                new String[] {
                    "null",
                    "{}",
                    "[]",
                    "{\"memberId\":1}",
                    "{\"memberId\":\"0\"}",
                    "{\"memberId\":\"01\"}",
                    "{\"memberId\":\"-1\"}",
                    "{\"memberId\":\"9223372036854775808\"}",
                    "{\"memberId\":\"1\",\"shopId\":\"2\"}",
                    "{\"memberId\":\"1\",\"staffId\":\"2\"}"
                }) {
            doReturn(json.readTree(body)).when(profiles).current(anyString());
            status(503, () -> access.require(HEADER));
        }
        doReturn(null).when(profiles).current(anyString());
        status(503, () -> access.require(HEADER));
    }

    private static FeignException httpFailure(int status) {
        var request =
                Request.create(
                        Request.HttpMethod.GET,
                        "http://fixture/self",
                        Map.of(),
                        null,
                        StandardCharsets.UTF_8,
                        null);
        return FeignException.errorStatus(
                "self",
                Response.builder()
                        .status(status)
                        .reason("fixture")
                        .request(request)
                        .headers(Map.of())
                        .build());
    }

    private static void status(int expected, Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(expected));
    }
}
