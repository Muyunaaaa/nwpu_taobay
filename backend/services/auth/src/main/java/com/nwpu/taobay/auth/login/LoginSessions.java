package com.nwpu.taobay.auth.login;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LoginSessions implements OpaqueTokenIntrospector {
    private static final int TOKEN_SECONDS = 900;
    private static final int MAX_SESSION_SECONDS = 86400;
    private static final String REALM = "login:session";
    private final OpaqueSessions store;
    private final ObjectMapper json;
    private final Clock clock;

    public LoginSessions(OpaqueSessions store, ObjectMapper json, Clock clock) {
        this.store = store;
        this.json = json;
        this.clock = clock;
    }

    public Token create(UserCredentialsClient.Member member, String channel) {
        long now = clock.instant().getEpochSecond();
        String token;
        var session = new Session(member, now, channel, now + MAX_SESSION_SECONDS);
        try {
            token = store.create(REALM, json.writeValueAsString(session), TOKEN_SECONDS);
        } catch (JsonProcessingException failure) {
            throw unavailable();
        }
        return new Token(token, "Bearer", TOKEN_SECONDS, session.view());
    }

    @Override
    public OAuth2AuthenticatedPrincipal introspect(String token) {
        String id = OpaqueSessions.sessionId(token);
        try {
            String data = store.load(REALM, token);
            Session session = json.readValue(data, Session.class);
            if (clock.instant().getEpochSecond() >= session.absoluteExpiresAt()) throw invalid();
            return new DefaultOAuth2AuthenticatedPrincipal(session.member().memberId(),
                    Map.of("sessionId", id, "session", session), AuthorityUtils.createAuthorityList("ROLE_MEMBER"));
        } catch (DataAccessException | JsonProcessingException failure) {
            throw new OAuth2IntrospectionException("Session storage unavailable");
        }
    }

    public Token refresh(String oldToken, OAuth2AuthenticatedPrincipal principal) {
        Session session = principal.getAttribute("session");
        long seconds = Math.min(TOKEN_SECONDS, session.absoluteExpiresAt() - clock.instant().getEpochSecond());
        if (seconds <= 0) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expired");
        String replacement = store.rotate(REALM, oldToken, seconds);
        return new Token(replacement, "Bearer", seconds, session.view());
    }

    public void revoke(OAuth2AuthenticatedPrincipal principal) {
        // Revoke the family even if a concurrently authenticated refresh rotated its current token.
        store.revoke(REALM, principal.getAttribute("sessionId"));
    }

    public static View view(OAuth2AuthenticatedPrincipal principal) {
        Session session = principal.getAttribute("session");
        return session.view();
    }

    private static BadOpaqueTokenException invalid() { return new BadOpaqueTokenException("Invalid or expired token"); }
    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Session storage unavailable");
    }

    public record Session(UserCredentialsClient.Member member, long loginTime, String channel, long absoluteExpiresAt) {
        View view() { return new View(member, loginTime, channel); }
    }
    public record View(UserCredentialsClient.Member member, long loginTime, String channel) { }
    public record Token(String accessToken, String tokenType, long expiresIn, View session) {
        @Override public String toString() { return "Token[redacted]"; }
    }
}
