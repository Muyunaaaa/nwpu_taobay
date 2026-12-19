package com.nwpu.taobay.rbac.cleanup;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.rbac.platform.PlatformIdentity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@RestController
@Profile("rbac-db")
public class PlatformStaffCleanupController {
    private final PlatformStaffCleanup cleanup;
    private final String secret;

    public PlatformStaffCleanupController(
            PlatformStaffCleanup cleanup, @Value("${login.service-token:}") String secret) {
        this.cleanup = cleanup;
        this.secret = secret;
    }

    @PostMapping("/internal/platform-staff/cleanup")
    public ResponseEntity<Map<String, Boolean>> clean(
            @RequestHeader(value = "X-Login-Service-Token", defaultValue = "") String supplied,
            @RequestBody JsonNode body) {
        if (secret.length() < 32) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        if (!MessageDigest.isEqual(
                secret.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(FORBIDDEN);
        if (!body.isObject() || body.size() != 2) throw new ResponseStatusException(BAD_REQUEST);
        cleanup.clean(id(body, "staffId"), id(body, "operatorId"));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of("cleaned", true));
    }

    private static String id(JsonNode body, String field) {
        if (!body.path(field).isTextual()) throw new ResponseStatusException(BAD_REQUEST);
        try {
            return PlatformIdentity.id(body.path(field).textValue());
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
    }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(SERVICE_UNAVAILABLE)
    void unavailable() {}
}
