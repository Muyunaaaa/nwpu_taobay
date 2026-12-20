package com.nwpu.taobay.rbac.platform;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/** Only this explicit platform-realm internal endpoint is exposed in this foundation. */
@RestController
@Profile("rbac-db")
public class PlatformPermissionController {
    private final PlatformAuthentication authentication;
    private final PlatformPermissions permissions;
    private final String secret;

    public PlatformPermissionController(
            PlatformAuthentication authentication,
            PlatformPermissions permissions,
            @Value("${login.service-token}") String secret) {
        this.authentication = authentication;
        this.permissions = permissions;
        this.secret = secret;
    }

    @PostMapping("/internal/platform-permissions/check")
    public ResponseEntity<?> check(
            @RequestHeader(value = "X-Login-Service-Token", required = false) String token,
            @RequestBody JsonNode request) {
        if (secret.length() < 32) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        if (token == null
                || !MessageDigest.isEqual(
                        secret.getBytes(StandardCharsets.UTF_8),
                        token.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(FORBIDDEN);
        var identity = authentication.authenticate("Bearer " + text(request, "token"));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(
                        Map.of(
                                "allowed",
                                permissions.allowed(
                                        identity,
                                        text(request, "permissionCode"),
                                        text(request, "httpMethod"),
                                        text(request, "serverPath")),
                                "identity",
                                identity));
    }

    private static String text(JsonNode body, String key) {
        if (!body.path(key).isTextual()) throw new ResponseStatusException(BAD_REQUEST);
        return body.path(key).textValue();
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    @ResponseStatus(SERVICE_UNAVAILABLE)
    void unavailable() {}
}
