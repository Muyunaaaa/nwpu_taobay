package com.nwpu.taobay.auth.login;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Redis token storage shared by separate identity realms and one-use login challenges. */
@Component
public class OpaqueSessions {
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
    private static final DefaultRedisScript<String> CONSUME = new DefaultRedisScript<>("""
            if redis.call('HGET', KEYS[1], 'digest') ~= ARGV[1] then return '' end
            local data = redis.call('HGET', KEYS[1], 'data')
            redis.call('DEL', KEYS[1])
            return data
            """, String.class);
    private static final DefaultRedisScript<Long> ROTATE = new DefaultRedisScript<>("""
            if redis.call('HGET', KEYS[1], 'digest') ~= ARGV[1] then return 0 end
            redis.call('HSET', KEYS[1], 'digest', ARGV[2])
            redis.call('EXPIRE', KEYS[1], ARGV[3])
            return 1
            """, Long.class);
    private final StringRedisTemplate redis;
    private final SecureRandom random = new SecureRandom();

    public OpaqueSessions(StringRedisTemplate redis) { this.redis = redis; }

    public String create(String realm, String data, long seconds) {
        String id = UUID.randomUUID().toString().replace("-", "");
        String token = token(id);
        Long result = redis.execute(CREATE, List.of(key(realm, id)), digest(token), data, Long.toString(seconds));
        if (!Long.valueOf(1).equals(result)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Session storage unavailable");
        }
        return token;
    }

    public String load(String realm, String token) { return read(realm, token, LOAD); }

    public String consume(String realm, String token) { return read(realm, token, CONSUME); }

    private String read(String realm, String token, DefaultRedisScript<String> script) {
        String data = redis.execute(script, List.of(key(realm, sessionId(token))), digest(token));
        if (data == null || data.isEmpty()) throw invalid();
        return data;
    }

    public String rotate(String realm, String oldToken, long seconds) {
        if (seconds <= 0) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expired");
        String id = sessionId(oldToken);
        String replacement = token(id);
        Long result = redis.execute(ROTATE, List.of(key(realm, id)), digest(oldToken), digest(replacement),
                Long.toString(seconds));
        if (!Long.valueOf(1).equals(result)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Token already refreshed or revoked");
        }
        return replacement;
    }

    public void revoke(String realm, String id) { redis.delete(key(realm, id)); }

    public static String sessionId(String token) {
        if (token == null || !token.matches("[a-f0-9]{32}\\.[a-f0-9]{64}")) throw invalid();
        return token.substring(0, 32);
    }

    private String token(String id) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return id + "." + HexFormat.of().formatHex(bytes);
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }

    private static String key(String realm, String id) { return realm + ":{" + id + "}"; }
    private static BadOpaqueTokenException invalid() { return new BadOpaqueTokenException("Invalid or expired token"); }
}
