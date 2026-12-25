package com.nwpu.taobay.rbac.platform;

import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@Component
public class PlatformAuthentication {
    private final PlatformSessionsClient client;
    private final String secret;

    public PlatformAuthentication(
            PlatformSessionsClient client, @Value("${login.service-token}") String secret) {
        this.client = client;
        this.secret = secret;
    }

    public PlatformIdentity authenticate(String authorization) {
        if (authorization == null
                || !authorization.startsWith("Bearer ")
                || authorization.length() > 256) throw new ResponseStatusException(UNAUTHORIZED);
        if (secret.length() < 32) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        JsonNode body;
        try {
            body = client.inspect(secret, Map.of("token", authorization.substring(7)));
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(
                    SERVICE_UNAVAILABLE, "Platform authentication unavailable");
        }
        if (body == null || !body.path("active").isBoolean())
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        if (!body.path("active").booleanValue()) throw new ResponseStatusException(UNAUTHORIZED);
        try {
            var identity = body.path("identity");
            if (!identity.path("staffId").isTextual()
                    || !identity.path("credentialVersion").isTextual()
                    || identity.has("shopId")) throw new IllegalArgumentException();
            return new PlatformIdentity(
                    identity.path("staffId").textValue(),
                    identity.path("credentialVersion").textValue());
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Invalid platform identity");
        }
    }
}
