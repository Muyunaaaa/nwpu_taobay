package com.nwpu.taobay.auth.login;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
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
    private static final DefaultRedisScript<Long> CREATE = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[1]) == 1 then return 0 end
            redis.call('HSET', KEYS[1], 'digest', ARGV[1], 'data', ARGV[2])
            redis.call('EXPIRE', KEYS[1], ARGV[3])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<String> LOAD = new DefaultRedisScript<>("""
            if redis.call('HGET', KEYS[1], 'digest') == ARGV[1] then
                return redis.call('HGET', KEYS[1], 'data')
            end
            return ''
            """, String.class);
    private static final DefaultRedisScript<Long> ROTATE = new DefaultRedisScript<>("""
            if redis.call('HGET', KEYS[1], 'digest') ~= ARGV[1] then return 0 end
            redis.call('HSET', KEYS[1], 'digest', ARGV[2])
            redis.call('EXPIRE', KEYS[1], ARGV[3])
            return 1
            """, Long.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public LoginSessions(StringRedisTemplate redis, ObjectMapper json, Clock clock) {
        this.redis = redis;
        this.json = json;
        this.clock = clock;
    }

    public Token create(UserCredentialsClient.Member member, String channel) {
        long now = clock.instant().getEpochSecond();
        String id = UUID.randomUUID().toString().replace("-", "");
        String token = token(id);
        var session = new Session(member, now, channel, now + MAX_SESSION_SECONDS);
        try {
            Long result = redis.execute(CREATE, List.of(key(id)), digest(token), json.writeValueAsString(session),
                    Integer.toString(TOKEN_SECONDS));
            if (!Long.valueOf(1).equals(result)) throw unavailable();
        } catch (JsonProcessingException failure) {
            throw unavailable();
        }
        return new Token(token, "Bearer", TOKEN_SECONDS, session.view());
    }

    @Override
    public OAuth2AuthenticatedPrincipal introspect(String token) {
        String id = sessionId(token);
        try {
            String data = redis.execute(LOAD, List.of(key(id)), digest(token));
            if (data == null || data.isEmpty()) throw invalid();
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
        String id = principal.getAttribute("sessionId");
        long seconds = Math.min(TOKEN_SECONDS, session.absoluteExpiresAt() - clock.instant().getEpochSecond());
        if (seconds <= 0) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expired");
        String replacement = token(id);
        Long result = redis.execute(ROTATE, List.of(key(id)), digest(oldToken), digest(replacement), Long.toString(seconds));
        if (!Long.valueOf(1).equals(result)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Token already refreshed or revoked");
        }
        return new Token(replacement, "Bearer", seconds, session.view());
    }

    public void revoke(OAuth2AuthenticatedPrincipal principal) {
        // Revoke the family even if a concurrently authenticated refresh rotated its current token.
        redis.delete(key(principal.getAttribute("sessionId")));
    }

    public static View view(OAuth2AuthenticatedPrincipal principal) {
        Session session = principal.getAttribute("session");
        return session.view();
    }

    private String token(String id) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return id + "." + HexFormat.of().formatHex(bytes);
    }

    private static String sessionId(String token) {
        if (token == null || !token.matches("[a-f0-9]{32}\\.[a-f0-9]{64}")) throw invalid();
        return token.substring(0, 32);
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }

    private static BadOpaqueTokenException invalid() { return new BadOpaqueTokenException("Invalid or expired token"); }
    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Session storage unavailable");
    }
    private static String key(String id) { return "login:session:{" + id + "}"; }

    public record Session(UserCredentialsClient.Member member, long loginTime, String channel, long absoluteExpiresAt) {
        View view() { return new View(member, loginTime, channel); }
    }
    public record View(UserCredentialsClient.Member member, long loginTime, String channel) { }
    public record Token(String accessToken, String tokenType, long expiresIn, View session) {
        @Override public String toString() { return "Token[redacted]"; }
    }
}
