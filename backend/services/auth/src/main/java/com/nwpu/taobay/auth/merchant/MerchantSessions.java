package com.nwpu.taobay.auth.merchant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.auth.login.OpaqueSessions;
import java.time.Clock;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MerchantSessions {
    private static final String REALM = "merchant:session";
    private static final int TOKEN_SECONDS = 900;
    private final OpaqueSessions store;
    private final MerchantAccounts accounts;
    private final ObjectMapper json;
    private final Clock clock;

    public MerchantSessions(OpaqueSessions store, MerchantAccounts accounts, ObjectMapper json, Clock clock) {
        this.store = store;
        this.accounts = accounts;
        this.json = json;
        this.clock = clock;
    }

    public Token create(MerchantAccounts.Identity identity) {
        long now = clock.instant().getEpochSecond();
        var session = new Session(identity, now, now + 86400);
        try {
            return new Token(store.create(REALM, json.writeValueAsString(session), TOKEN_SECONDS),
                    "Bearer", TOKEN_SECONDS, session.view());
        } catch (JsonProcessingException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Session storage unavailable");
        }
    }

    public OAuth2AuthenticatedPrincipal introspect(String token) {
        try {
            var session = json.readValue(store.load(REALM, token), Session.class);
            if (session == null) {
                throw new OAuth2IntrospectionException("Merchant session storage unavailable");
            }
            if (clock.instant().getEpochSecond() >= session.absoluteExpiresAt() || !accounts.active(session.identity())) {
                throw new BadOpaqueTokenException("Invalid or expired merchant session");
            }
            return new DefaultOAuth2AuthenticatedPrincipal(session.identity().staffId(),
                    Map.of("sessionId", OpaqueSessions.sessionId(token), "merchantSession", session),
                    AuthorityUtils.createAuthorityList("ROLE_MERCHANT"));
        } catch (BadOpaqueTokenException invalid) { throw invalid; }
        catch (DataAccessException | JsonProcessingException | ResponseStatusException failure) {
            throw new OAuth2IntrospectionException("Merchant authentication unavailable");
        }
    }

    public Token refresh(String oldToken, OAuth2AuthenticatedPrincipal principal) {
        Session session = principal.getAttribute("merchantSession");
        long seconds = Math.min(TOKEN_SECONDS, session.absoluteExpiresAt() - clock.instant().getEpochSecond());
        return new Token(store.rotate(REALM, oldToken, seconds), "Bearer", seconds, session.view());
    }

    public void revoke(OAuth2AuthenticatedPrincipal principal) {
        store.revoke(REALM, principal.getAttribute("sessionId"));
    }

    public static View view(OAuth2AuthenticatedPrincipal principal) {
        Session session = principal.getAttribute("merchantSession");
        return session.view();
    }

    public static boolean isMerchant(OAuth2AuthenticatedPrincipal principal) {
        return principal.getAuthorities().stream().anyMatch(authority -> authority.getAuthority().equals("ROLE_MERCHANT"));
    }

    public record Session(MerchantAccounts.Identity identity, long loginTime, long absoluteExpiresAt) {
        View view() { return new View("MERCHANT", identity.staffId(), identity.shopId(), loginTime); }
    }
    public record View(String actorType, String staffId, String shopId, long loginTime) { }
    public record Token(String accessToken, String tokenType, long expiresIn, View session) {
        @Override public String toString() { return "MerchantToken[redacted]"; }
    }
}
