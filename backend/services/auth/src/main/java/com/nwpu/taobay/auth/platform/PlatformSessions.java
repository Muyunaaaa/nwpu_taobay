package com.nwpu.taobay.auth.platform;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.auth.login.OpaqueSessions;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.Map;

@Service
public class PlatformSessions {
    private static final String REALM = "platform:session";
    private static final int TOKEN_SECONDS = 900;
    private final OpaqueSessions store;
    private final PlatformAccounts accounts;
    private final ObjectMapper json;
    private final Clock clock;

    public PlatformSessions(
            OpaqueSessions store, PlatformAccounts accounts, ObjectMapper json, Clock clock) {
        this.store = store;
        this.accounts = accounts;
        this.json = json;
        this.clock = clock;
    }

    public Token create(PlatformAccounts.Identity identity) {
        long now = clock.instant().getEpochSecond();
        var session = new Session(identity, now, now + 86400);
        try {
            return new Token(
                    store.create(REALM, json.writeValueAsString(session), TOKEN_SECONDS),
                    "Bearer",
                    TOKEN_SECONDS,
                    session.view());
        } catch (JsonProcessingException failure) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Session storage unavailable");
        }
    }

    public OAuth2AuthenticatedPrincipal introspect(String token) {
        try {
            var session = json.readValue(store.load(REALM, token), Session.class);
            if (session == null) {
                throw new OAuth2IntrospectionException("Platform session storage unavailable");
            }
            if (clock.instant().getEpochSecond() >= session.absoluteExpiresAt()
                    || !accounts.active(session.identity())) {
                throw new BadOpaqueTokenException("Invalid or expired platform session");
            }
            return new DefaultOAuth2AuthenticatedPrincipal(
                    session.identity().staffId(),
                    Map.of(
                            "sessionId",
                            OpaqueSessions.sessionId(token),
                            "platformSession",
                            session),
                    AuthorityUtils.createAuthorityList("ROLE_PLATFORM"));
        } catch (BadOpaqueTokenException invalid) {
            throw invalid;
        } catch (DataAccessException | JsonProcessingException | ResponseStatusException failure) {
            throw new OAuth2IntrospectionException("Platform authentication unavailable");
        }
    }

    public Token refresh(String oldToken, OAuth2AuthenticatedPrincipal principal) {
        Session session = principal.getAttribute("platformSession");
        long seconds =
                Math.min(
                        TOKEN_SECONDS,
                        session.absoluteExpiresAt() - clock.instant().getEpochSecond());
        return new Token(store.rotate(REALM, oldToken, seconds), "Bearer", seconds, session.view());
    }

    public void revoke(OAuth2AuthenticatedPrincipal principal) {
        store.revoke(REALM, principal.getAttribute("sessionId"));
    }

    public static View view(OAuth2AuthenticatedPrincipal principal) {
        Session session = principal.getAttribute("platformSession");
        return session.view();
    }

    public static boolean isPlatform(OAuth2AuthenticatedPrincipal principal) {
        return principal.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_PLATFORM"));
    }

    public record Session(
            PlatformAccounts.Identity identity, long loginTime, long absoluteExpiresAt) {
        View view() {
            return new View("PLATFORM", identity.staffId(), loginTime);
        }
    }

    public record View(String actorType, String staffId, long loginTime) {}

    public record Token(String accessToken, String tokenType, long expiresIn, View session) {
        @Override
        public String toString() {
            return "PlatformToken[redacted]";
        }
    }
}
