package com.nwpu.taobay.rbac.permission;

import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@Component
public class MerchantAuthentication {
    private final AuthSessionsClient client;
    private final String serviceToken;

    public MerchantAuthentication(
            AuthSessionsClient client, @Value("${login.service-token}") String token) {
        serviceToken = token;
        this.client = client;
    }

    public MerchantIdentity authenticate(String authorization) {
        if (authorization == null
                || !authorization.startsWith("Bearer ")
                || authorization.length() > 256) throw new ResponseStatusException(UNAUTHORIZED);
        if (serviceToken.length() < 32) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        JsonNode body;
        try {
            body = client.inspect(serviceToken, Map.of("token", authorization.substring(7)));
        } catch (RuntimeException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Authentication unavailable");
        }
        if (body == null || !body.path("active").isBoolean())
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        if (!body.path("active").booleanValue()) throw new ResponseStatusException(UNAUTHORIZED);
        var identity = body.path("identity");
        try {
            for (String key : new String[] {"staffId", "shopId", "credentialVersion"})
                if (!identity.path(key).isTextual()) throw new IllegalArgumentException();
            return new MerchantIdentity(
                    identity.path("staffId").textValue(),
                    identity.path("shopId").textValue(),
                    identity.path("credentialVersion").textValue());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    SERVICE_UNAVAILABLE, "Invalid authentication response");
        }
    }
}
