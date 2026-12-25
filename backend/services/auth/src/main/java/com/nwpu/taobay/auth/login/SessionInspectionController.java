package com.nwpu.taobay.auth.login;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Service-only session verification. User still checks its current account status and row ownership. */
@RestController
public class SessionInspectionController {
    private final LoginSessions sessions;
    private final String serviceToken;

    public SessionInspectionController(LoginSessions sessions,
            @Value("${login.service-token:}") String serviceToken) {
        this.sessions = sessions;
        this.serviceToken = serviceToken;
    }

    @PostMapping("/internal/member-sessions/introspect")
    public ResponseEntity<Inspection> inspect(
            @RequestHeader(value = "X-Login-Service-Token", defaultValue = "") String supplied,
            @RequestBody Token request) {
        if (serviceToken.length() < 32 || !MessageDigest.isEqual(serviceToken.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        try {
            var principal = sessions.introspect(request.token());
            return response(new Inspection(true, principal.getName()));
        } catch (BadOpaqueTokenException invalid) {
            return response(new Inspection(false, null));
        } catch (OAuth2IntrospectionException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Session storage unavailable");
        }
    }

    private static ResponseEntity<Inspection> response(Inspection inspection) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection);
    }

    public record Token(String token) {
        @Override public String toString() { return "SessionToken[redacted]"; }
    }
    public record Inspection(boolean active, String memberId) { }
}
