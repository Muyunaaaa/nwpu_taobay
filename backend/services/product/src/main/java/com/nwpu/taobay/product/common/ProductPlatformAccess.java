package com.nwpu.taobay.product.common;

import static org.springframework.http.HttpStatus.*;

import com.fasterxml.jackson.databind.JsonNode;

import feign.FeignException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@Component
public class ProductPlatformAccess {
    private final ProductPlatformPermissionsClient permissions;
    private final String secret;

    public ProductPlatformAccess(
            ProductPlatformPermissionsClient permissions,
            @Value("${login.service-token:}") String secret) {
        this.permissions = permissions;
        this.secret = secret;
    }

    public ProductPlatformActor require(
            String authorization, String permissionCode, String method, String path) {
        if (authorization == null
                || !authorization.startsWith("Bearer ")
                || authorization.length() <= 7
                || authorization.length() > 256) throw new ResponseStatusException(UNAUTHORIZED);
        if (secret.length() < 32) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        JsonNode response;
        try {
            response =
                    permissions.check(
                            secret,
                            Map.of(
                                    "token",
                                    authorization.substring(7),
                                    "permissionCode",
                                    permissionCode,
                                    "httpMethod",
                                    method,
                                    "serverPath",
                                    path));
        } catch (FeignException e) {
            if (e.status() == 401) throw new ResponseStatusException(UNAUTHORIZED);
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Authorization unavailable");
        } catch (RuntimeException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Authorization unavailable");
        }
        if (response == null || !response.path("allowed").isBoolean())
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        var identity = response.path("identity");
        if (!identity.isObject() || identity.size() != 2 || identity.has("shopId"))
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Invalid platform identity");
        ProductPlatformActor actor;
        try {
            for (String key : new String[] {"staffId", "credentialVersion"})
                if (!identity.path(key).isTextual()) throw new IllegalArgumentException();
            actor =
                    new ProductPlatformActor(
                            identity.path("staffId").textValue(),
                            identity.path("credentialVersion").textValue());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    SERVICE_UNAVAILABLE, "Invalid authorization response");
        }
        if (!response.path("allowed").booleanValue()) throw new ResponseStatusException(FORBIDDEN);
        return actor;
    }
}
