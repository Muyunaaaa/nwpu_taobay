package com.nwpu.taobay.multishop.account;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("shop-db")
public class ShopCredentialController {
    private final ShopAccounts accounts;
    private final String token;

    public ShopCredentialController(ShopAccounts accounts, @Value("${login.service-token:}") String token) {
        this.accounts = accounts;
        this.token = token;
    }

    @PostMapping("/internal/shop-credentials/verify")
    public ResponseEntity<Result> verify(
            @RequestHeader(value = "X-Login-Service-Token", defaultValue = "") String supplied,
            @RequestBody JsonNode body) {
        authorize(supplied);
        if (!body.path("username").isTextual() || !body.path("password").isTextual()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var request = new Credentials(body.path("username").textValue(), body.path("password").textValue());
        if (!ShopAccounts.validAccountText(request.username()) || !ShopAccounts.validAccountText(request.password())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            var identity = accounts.verifyPassword(request.username(), request.password());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new Result(identity.isPresent() ? "VALID" : "INVALID", identity.orElse(null)));
        } catch (DataAccessException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    @PostMapping("/internal/shop-accounts/inspect")
    public ResponseEntity<Inspection> inspect(
            @RequestHeader(value = "X-Login-Service-Token", defaultValue = "") String supplied,
            @RequestBody JsonNode body) {
        authorize(supplied);
        long staffId = positiveId(body, "staffId");
        long shopId = positiveId(body, "shopId");
        long version = positiveId(body, "credentialVersion");
        try {
            var identity = accounts.activeIdentity(staffId, shopId, version);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new Inspection(identity.isPresent(), identity.orElse(null)));
        } catch (DataAccessException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private void authorize(String supplied) {
        if (token.length() < 32 || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static long positiveId(JsonNode body, String field) {
        try {
            if (!body.path(field).isTextual()) throw new NumberFormatException();
            long id = Long.parseLong(body.path(field).textValue());
            if (id <= 0) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    public record Inspection(boolean active, ShopAccounts.Identity identity) { }

    public record Credentials(String username, String password) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }

    public record Result(String status, ShopAccounts.Identity identity) { }
}
