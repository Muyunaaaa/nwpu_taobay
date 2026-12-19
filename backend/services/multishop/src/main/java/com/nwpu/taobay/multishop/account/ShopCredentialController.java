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
        if (token.length() < 32 || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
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

    public record Credentials(String username, String password) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }

    public record Result(String status, ShopAccounts.Identity identity) { }
}
