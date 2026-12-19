package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.*;

import feign.FeignException;
import feign.Request;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

class ProductAccessTests {
    private final ObjectMapper json = new ObjectMapper();
    private final ProductPermissionsClient client = mock(ProductPermissionsClient.class);
    private final ProductAccess access = new ProductAccess(client, "s".repeat(32));
    private static final String PATH = "/mall4cloud_product/admin/attr";

    @Test
    void forwardsExactBindingAndUsesOnlyTrustedStringIdentity() throws Exception {
        when(client.check(anyString(), any()))
                .thenReturn(
                        json.readTree(
                                """
{"allowed":true,"identity":{"staffId":"9007199254740993","shopId":"12","credentialVersion":"3"}}
"""));
        assertThat(access.require("Bearer merchant", "product:attr:create", "POST", PATH))
                .isEqualTo(new ProductActor("9007199254740993", "12", "3"));
        verify(client)
                .check(
                        "s".repeat(32),
                        Map.of(
                                "token",
                                "merchant",
                                "permissionCode",
                                "product:attr:create",
                                "httpMethod",
                                "POST",
                                "serverPath",
                                PATH));
    }

    @Test
    void rejectsMissingCredentialsAndMissingSecretBeforeCallingRbac() {
        for (String header :
                new String[] {null, "Basic token", "Bearer ", "Bearer " + "x".repeat(256)})
            assertStatus(401, () -> access.require(header, "read", "GET", PATH));
        assertStatus(
                503,
                () -> new ProductAccess(client, "").require("Bearer valid", "read", "GET", PATH));
        verifyNoInteractions(client);
    }

    @Test
    void failsClosedForDeniedMalformedAndUnavailablePermissions() throws Exception {
        when(client.check(anyString(), any()))
                .thenReturn(
                        json.readTree(
                                """
{"allowed":false,"identity":{"staffId":"1","shopId":"2","credentialVersion":"3"}}
"""));
        assertStatus(403, () -> access.require("Bearer valid", "read", "GET", PATH));
        for (String body :
                new String[] {
                    "{}",
                    "null",
                    "{\"allowed\":true}",
                    "{\"allowed\":true,\"identity\":{\"staffId\":1,\"shopId\":\"2\",\"credentialVersion\":\"3\"}}",
                    "{\"allowed\":true,\"identity\":{\"staffId\":\"1\",\"shopId\":\"0\",\"credentialVersion\":\"3\"}}"
                }) {
            when(client.check(anyString(), any())).thenReturn(json.readTree(body));
            assertStatus(503, () -> access.require("Bearer valid", "read", "GET", PATH));
        }
        when(client.check(anyString(), any())).thenThrow(new IllegalStateException("offline"));
        assertStatus(503, () -> access.require("Bearer valid", "read", "GET", PATH));
    }

    @Test
    void preservesUnauthenticatedStatusButDoesNotExposeInternalServiceFailures() {
        Request request =
                Request.create(
                        Request.HttpMethod.POST,
                        "http://fixture/check",
                        Map.of(),
                        null,
                        StandardCharsets.UTF_8,
                        null);
        when(client.check(anyString(), any()))
                .thenThrow(new FeignException.Unauthorized("expired", request, null, Map.of()));
        assertStatus(401, () -> access.require("Bearer expired", "read", "GET", PATH));
        reset(client);
        when(client.check(anyString(), any()))
                .thenThrow(
                        new FeignException.Forbidden(
                                "bad service credential", request, null, Map.of()));
        assertStatus(503, () -> access.require("Bearer valid", "read", "GET", PATH));
    }

    @Test
    void leafUsesSeparateTagsAndFailsClosedWithoutFallbackIds() {
        ProductLeafClient leaf = mock(ProductLeafClient.class);
        ProductIds ids = new ProductIds(leaf);
        when(leaf.next("product_category")).thenReturn("9007199254740993");
        when(leaf.next("product_attr")).thenReturn("4000000");
        assertThat(ids.next("category")).isEqualTo("9007199254740993");
        assertThat(ids.next("attr")).isEqualTo("4000000");
        for (String value : new String[] {null, "0", "-1", "1.1", "9223372036854775808", " 42"}) {
            when(leaf.next("product_attr")).thenReturn(value);
            assertStatus(503, () -> ids.next("attr"));
        }
        when(leaf.next("product_attr")).thenThrow(new IllegalStateException("offline"));
        assertStatus(503, () -> ids.next("attr"));
        assertThatThrownBy(() -> ids.next("member")).isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertStatus(
            int status, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(status));
    }
}
