package com.nwpu.taobay.auth.login;

import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Serialize password checks per phone so concurrent requests cannot bypass the fifth failure. */
@Service
public class LoginAttempts {
    private static final DefaultRedisScript<Long> BEGIN = new DefaultRedisScript<>("""
            if tonumber(redis.call('GET', KEYS[1]) or '0') >= 5 then return -1 end
            if redis.call('SET', KEYS[2], ARGV[1], 'NX', 'EX', 15) then return 1 end
            return 0
            """, Long.class);
    private static final DefaultRedisScript<Long> FINISH = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[2]) ~= ARGV[1] then return -1 end
            local count = 0
            if ARGV[2] == 'VALID' then
                redis.call('DEL', KEYS[1])
            elseif ARGV[2] == 'INVALID' then
                count = redis.call('INCR', KEYS[1])
                if count >= 5 then redis.call('EXPIRE', KEYS[1], 900) end
            end
            redis.call('DEL', KEYS[2])
            return count
            """, Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);
    private final StringRedisTemplate redis;

    public LoginAttempts(StringRedisTemplate redis) { this.redis = redis; }

    public String begin(String phone) {
        String lease = UUID.randomUUID().toString();
        Long result = redis.execute(BEGIN, keys(phone), lease);
        if (Long.valueOf(-1).equals(result)) throw locked();
        if (!Long.valueOf(1).equals(result)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "A login attempt is already in progress");
        }
        return lease;
    }

    public void finish(String phone, String lease, String result) {
        Long count = redis.execute(FINISH, keys(phone), lease, result);
        if (count == null || count < 0) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Login attempt expired; retry");
        }
        if (count >= 5) throw locked();
    }

    public void release(String phone, String lease) {
        redis.execute(RELEASE, List.of(keys(phone).get(1)), lease);
    }

    private static ResponseStatusException locked() {
        return new ResponseStatusException(HttpStatus.LOCKED, "Account locked; retry after 15 minutes");
    }

    private static List<String> keys(String phone) {
        String base = "login:{" + phone + "}";
        return List.of(base + ":failures", base + ":lease");
    }
}
