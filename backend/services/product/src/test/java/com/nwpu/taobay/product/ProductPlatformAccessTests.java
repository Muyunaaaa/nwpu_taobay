package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.ProductPlatformAccess;
import com.nwpu.taobay.product.common.ProductPlatformActor;
import com.nwpu.taobay.product.common.ProductPlatformPermissionsClient;

import feign.FeignException;
import feign.Request;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

class ProductPlatformAccessTests {
    private static final String PATH = "/mall4cloud_product/admin/attr";
    private final ObjectMapper json = new ObjectMapper();
    private final ProductPlatformPermissionsClient client =
            mock(ProductPlatformPermissionsClient.class);
    private final ProductPlatformAccess access = new ProductPlatformAccess(client, "s".repeat(32));

    @Test
    void forwardsExactPermissionBindingAndAcceptsPlatformIdentityWithoutShop() throws Exception {
        doReturn(
                        json.readTree(
                                """
{"allowed":true,"identity":{"staffId":"9007199254740993","credentialVersion":"3"}}
"""))
                .when(client)
                .check(anyString(), any());
        var actor = access.require("Bearer platform", "product:attr:create", "POST", PATH);
        assertThat(actor).isEqualTo(new ProductPlatformActor("9007199254740993", "3"));
        assertThat(json.valueToTree(actor).has("shopId")).isFalse();
        verify(client)
                .check(
                        "s".repeat(32),
                        Map.of(
                                "token",
                                "platform",
                                "permissionCode",
                                "product:attr:create",
                                "httpMethod",
                                "POST",
                                "serverPath",
                                PATH));
    }

    @Test
    void validatesCredentialsBeforeCallingDependency() {
        for (String token : new String[] {null, "Basic x", "Bearer ", "Bearer " + "x".repeat(256)})
            status(401, () -> access.require(token, "read", "GET", PATH));
        status(
                503,
                () ->
                        new ProductPlatformAccess(client, "short")
                                .require("Bearer valid", "read", "GET", PATH));
        verifyNoInteractions(client);
    }

    @Test
    void rejectsDeniedAndMalformedOrMerchantIdentity() throws Exception {
        doReturn(
                        json.readTree(
                                """
{"allowed":false,"identity":{"staffId":"1","credentialVersion":"2"}}
"""))
                .when(client)
                .check(anyString(), any());
        status(403, () -> access.require("Bearer valid", "read", "GET", PATH));
        for (String body :
                new String[] {
                    "null",
                    "{}",
                    "{\"allowed\":true}",
                    "{\"allowed\":\"true\",\"identity\":{\"staffId\":\"1\",\"credentialVersion\":\"2\"}}",
                    "{\"allowed\":true,\"identity\":{\"staffId\":\"1\",\"credentialVersion\":\"2\",\"shopId\":\"0\"}}",
                    "{\"allowed\":true,\"identity\":{\"staffId\":\"1\",\"credentialVersion\":\"2\",\"shopId\":\"97\"}}",
                    "{\"allowed\":true,\"identity\":{\"staffId\":1,\"credentialVersion\":\"2\"}}",
                    "{\"allowed\":true,\"identity\":{\"staffId\":\"1\",\"credentialVersion\":\"0\"}}"
                }) {
            doReturn(json.readTree(body)).when(client).check(anyString(), any());
            status(503, () -> access.require("Bearer valid", "read", "GET", PATH));
        }
        doReturn(null).when(client).check(anyString(), any());
        status(503, () -> access.require("Bearer valid", "read", "GET", PATH));
    }

    @Test
    void preservesSession401AndMapsDependencyFaultsTo503() {
        Request request =
                Request.create(
                        Request.HttpMethod.POST,
                        "http://fixture/check",
                        Map.of(),
                        null,
                        StandardCharsets.UTF_8,
                        null);
        doThrow(new FeignException.Unauthorized("expired", request, null, Map.of()))
                .when(client)
                .check(anyString(), any());
        status(401, () -> access.require("Bearer expired", "read", "GET", PATH));
        doThrow(new FeignException.Forbidden("service credential", request, null, Map.of()))
                .when(client)
                .check(anyString(), any());
        status(503, () -> access.require("Bearer valid", "read", "GET", PATH));
        doThrow(new IllegalStateException("offline")).when(client).check(anyString(), any());
        status(503, () -> access.require("Bearer valid", "read", "GET", PATH));
    }

    private static void status(int expected, Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(expected));
    }
}
