package com.nwpu.taobay.auth.merchant;

import cloud.tianai.captcha.cache.CacheStore;
import cloud.tianai.captcha.common.AnyMap;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

final class RedisCaptchaCache implements CacheStore {
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local exists = redis.call('EXISTS', KEYS[1])
            local value = redis.call('INCRBY', KEYS[1], ARGV[1])
            if exists == 0 then redis.call('PEXPIRE', KEYS[1], ARGV[2]) end
            return value
            """, Long.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    RedisCaptchaCache(StringRedisTemplate redis, ObjectMapper json) { this.redis = redis; this.json = json; }

    @Override public AnyMap getCache(String key) { return decode(redis.opsForValue().get(key)); }
    @Override public AnyMap getAndRemoveCache(String key) { return decode(redis.opsForValue().getAndDelete(key)); }

    @Override public boolean setCache(String key, AnyMap data, Long expire, TimeUnit unit) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(data), Duration.ofMillis(unit.toMillis(expire)));
            return true;
        } catch (JsonProcessingException failure) { throw new IllegalStateException("Captcha cache unavailable"); }
    }

    @Override public Long incr(String key, long delta, Long expire, TimeUnit unit) {
        return redis.execute(INCREMENT, List.of(key), Long.toString(delta), Long.toString(unit.toMillis(expire)));
    }

    @Override public Long getLong(String key) {
        String value = redis.opsForValue().get(key);
        return value == null ? null : Long.valueOf(value);
    }

    private AnyMap decode(String data) {
        if (data == null) return null;
        try { return new AnyMap(json.readValue(data, new TypeReference<Map<String, Object>>() { })); }
        catch (JsonProcessingException failure) { throw new IllegalStateException("Captcha cache unavailable"); }
    }

    @Override public void close() { /* The Spring-owned Redis connection remains shared. */ }
}
