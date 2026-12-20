package com.nwpu.taobay.auth.platform;

import com.fasterxml.jackson.databind.JsonNode;

import feign.FeignException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

@Component
public class PlatformAccounts {
    private final PlatformCredentialsClient platform;
    private final String secret;

    public PlatformAccounts(
            PlatformCredentialsClient platform, @Value("${login.service-token:}") String secret) {
        this.platform = platform;
        this.secret = secret;
    }

    public Optional<Identity> verify(String username, String password) {
        configured();
        try {
            var result =
                    platform.verify(
                            secret, new PlatformCredentialsClient.Credentials(username, password));
            if (result == null || !result.path("status").isTextual()) throw unavailable();
            if ("VALID".equals(result.path("status").textValue()))
                return Optional.of(identity(result.path("identity")));
            if ("INVALID".equals(result.path("status").textValue())
                    && result.path("identity").isNull()) {
                return Optional.empty();
            }
            throw unavailable();
        } catch (FeignException failure) {
            throw unavailable();
        }
    }

    public boolean active(Identity identity) {
        configured();
        if (identity == null
                || !positive(identity.staffId())
                || !positive(identity.credentialVersion())) throw unavailable();
        try {
            var result = platform.inspect(secret, identity);
            if (result == null || !result.path("active").isBoolean()) throw unavailable();
            if (!result.path("active").booleanValue()) return false;
            if (!identity.equals(identity(result.path("identity")))) throw unavailable();
            return true;
        } catch (FeignException failure) {
            throw unavailable();
        }
    }

    private void configured() {
        if (secret.length() < 32) throw unavailable();
    }

    private static Identity identity(JsonNode node) {
        if (node.has("shopId")) throw unavailable();
        return new Identity(positive(node, "staffId"), positive(node, "credentialVersion"));
    }

    private static String positive(JsonNode node, String field) {
        try {
            if (!node.path(field).isTextual() || !positive(node.path(field).textValue()))
                throw unavailable();
            return node.path(field).textValue();
        } catch (NumberFormatException invalid) {
            throw unavailable();
        }
    }

    private static boolean positive(String value) {
        try {
            return value != null && value.matches("[1-9][0-9]{0,18}") && Long.parseLong(value) > 0;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Platform credential service unavailable");
    }

    public record Identity(String staffId, String credentialVersion) {}
}
