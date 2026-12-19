package com.nwpu.taobay.auth.merchant;

import com.fasterxml.jackson.databind.JsonNode;
import feign.FeignException;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class MerchantAccounts {
    private final ShopCredentialsClient shops;
    private final String secret;

    public MerchantAccounts(ShopCredentialsClient shops, @Value("${login.service-token:}") String secret) {
        this.shops = shops;
        this.secret = secret;
    }

    public Optional<Identity> verify(String username, String password) {
        configured();
        try {
            var result = shops.verify(secret, new ShopCredentialsClient.Credentials(username, password));
            if (result == null || !result.path("status").isTextual()) throw unavailable();
            if ("VALID".equals(result.path("status").textValue())) return Optional.of(identity(result.path("identity")));
            if ("INVALID".equals(result.path("status").textValue()) && result.path("identity").isNull()) {
                return Optional.empty();
            }
            throw unavailable();
        } catch (FeignException failure) { throw unavailable(); }
    }

    public boolean active(Identity identity) {
        configured();
        if (identity == null || !positive(identity.staffId()) || !positive(identity.shopId())
                || !positive(identity.credentialVersion())) throw unavailable();
        try {
            var result = shops.inspect(secret, identity);
            if (result == null || !result.path("active").isBoolean()) throw unavailable();
            if (!result.path("active").booleanValue()) return false;
            if (!identity.equals(identity(result.path("identity")))) throw unavailable();
            return true;
        } catch (FeignException failure) { throw unavailable(); }
    }

    private void configured() { if (secret.length() < 32) throw unavailable(); }

    private static Identity identity(JsonNode node) {
        return new Identity(positive(node, "staffId"), positive(node, "shopId"), positive(node, "credentialVersion"));
    }

    private static String positive(JsonNode node, String field) {
        try {
            if (!node.path(field).isTextual() || Long.parseLong(node.path(field).textValue()) <= 0) throw unavailable();
            return node.path(field).textValue();
        } catch (NumberFormatException invalid) { throw unavailable(); }
    }

    private static boolean positive(String value) {
        try { return value != null && Long.parseLong(value) > 0; }
        catch (NumberFormatException invalid) { return false; }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Shop credential service unavailable");
    }

    public record Identity(String staffId, String shopId, String credentialVersion) { }
}
