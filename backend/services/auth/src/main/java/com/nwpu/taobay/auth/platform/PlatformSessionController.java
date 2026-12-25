package com.nwpu.taobay.auth.platform;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@RestController
public class PlatformSessionController {
    private final PlatformSessions sessions;
    private final String secret;

    public PlatformSessionController(
            PlatformSessions sessions, @Value("${login.service-token:}") String secret) {
        this.sessions = sessions;
        this.secret = secret;
    }

    @PostMapping("/internal/platform-sessions/introspect")
    public ResponseEntity<Inspection> inspect(
            @RequestHeader(value = "X-Login-Service-Token", defaultValue = "") String supplied,
            @RequestBody JsonNode body) {
        if (secret.length() < 32
                || !MessageDigest.isEqual(
                        secret.getBytes(StandardCharsets.UTF_8),
                        supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String token = com.nwpu.taobay.auth.merchant.MerchantCaptchaController.text(body, "token");
        try {
            var principal = sessions.introspect(token);
            var session = principal.<PlatformSessions.Session>getAttribute("platformSession");
            return result(new Inspection(true, session.identity()));
        } catch (BadOpaqueTokenException invalid) {
            return result(new Inspection(false, null));
        } catch (OAuth2IntrospectionException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private static ResponseEntity<Inspection> result(Inspection inspection) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection);
    }

    public record Inspection(boolean active, PlatformAccounts.Identity identity) {}
}
