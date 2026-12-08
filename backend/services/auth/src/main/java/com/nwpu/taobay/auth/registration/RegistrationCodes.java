package com.nwpu.taobay.auth.registration;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RegistrationCodes {
    private static final DefaultRedisScript<Long> ISSUE = script("scripts/issue-registration-code.lua");
    private static final DefaultRedisScript<Long> CONSUME = script("scripts/consume-registration-code.lua");
    private static final DefaultRedisScript<Long> READY = new DefaultRedisScript<>("""
            if redis.call('HGET', KEYS[1], 'digest') == ARGV[1] then
                return redis.call('HSET', KEYS[1], 'ready', '1')
            end
            return 0
            """, Long.class);
    private static final DefaultRedisScript<Long> DISCARD = new DefaultRedisScript<>("""
            if redis.call('HGET', KEYS[1], 'digest') == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);
    private final StringRedisTemplate redis;
    private final BizSmsClient sms;
    private final String token;
    private final String hashSecret;
    private final SecureRandom random = new SecureRandom();

    public RegistrationCodes(StringRedisTemplate redis, BizSmsClient sms,
            @Value("${registration.service-token:}") String token,
            @Value("${registration.code-secret:}") String hashSecret) {
        this.redis = redis;
        this.sms = sms;
        this.token = token;
        this.hashSecret = hashSecret;
    }

    public void send(String phone, String purpose) {
        validate(phone, purpose);
        requireConfiguration();
        String code = String.format(java.util.Locale.ROOT, "%06d", random.nextInt(1_000_000));
        String digest = digest(phone, code);
        try {
            Long issued = redis.execute(ISSUE, List.of(key(phone), key(phone) + ":cooldown",
                    key(phone) + ":daily"), digest);
            if (!Long.valueOf(1).equals(issued)) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "SMS send limit reached");
            }
            try {
                sms.send(token, new BizSmsClient.Message(phone, code, 600));
                redis.execute(READY, List.of(key(phone)), digest);
            } catch (RuntimeException failure) {
                // Keep rate limits even on delivery failure; never leave an undelivered code usable.
                redis.execute(DISCARD, List.of(key(phone)), digest);
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "SMS delivery unavailable");
            }
        } catch (org.springframework.dao.DataAccessException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Verification storage unavailable");
        }
    }

    public void consume(String phone, String purpose, String code) {
        validate(phone, purpose);
        if (code == null || !code.matches("[0-9]{6}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A six digit code is required");
        }
        requireConfiguration();
        try {
            Long result = redis.execute(CONSUME, List.of(key(phone)), digest(phone, code));
            if (!Long.valueOf(1).equals(result)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        Long.valueOf(-1).equals(result) ? "Code expired or already used" : "Invalid code");
            }
        } catch (org.springframework.dao.DataAccessException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Verification storage unavailable");
        }
    }

    private void requireConfiguration() {
        if (token.length() < 32 || hashSecret.length() < 32) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Registration is not configured");
        }
    }

    private String digest(String phone, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hashSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((phone + ":REGISTER:" + code)
                    .getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC unavailable", failure);
        }
    }

    private static void validate(String phone, String purpose) {
        if (phone == null || !phone.matches("1[3-9][0-9]{9}") || !"REGISTER".equals(purpose)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Valid phone and REGISTER purpose required");
        }
    }

    private static DefaultRedisScript<Long> script(String path) {
        var script = new DefaultRedisScript<Long>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(Long.class);
        return script;
    }

    private static String key(String phone) { return "registration:{" + phone + "}:code"; }
}
