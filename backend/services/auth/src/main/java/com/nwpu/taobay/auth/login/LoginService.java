package com.nwpu.taobay.auth.login;

import feign.FeignException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LoginService {
    private final UserCredentialsClient users;
    private final LoginAttempts attempts;
    private final LoginSessions sessions;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final String token;

    public LoginService(UserCredentialsClient users, LoginAttempts attempts, LoginSessions sessions,
            JdbcTemplate jdbc, Clock clock, @Value("${login.service-token:}") String token) {
        this.users = users;
        this.attempts = attempts;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.clock = clock;
        this.token = token;
    }

    public LoginSessions.Token login(String phone, String password, String ip, String userAgent) {
        if (phone == null || !phone.matches("1[3-9][0-9]{9}") || password == null || password.isEmpty()
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Valid phone and password required");
        }
        if (token.length() < 32) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Login is not configured");
        }
        try {
            String lease = attempts.begin(phone);
            try {
                var result = users.verify(token, new UserCredentialsClient.Credentials(phone, password));
                if (result == null || result.status() == null || !java.util.Set.of("VALID", "INVALID", "UNREGISTERED").contains(result.status())) {
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Credential service unavailable");
                }
                if ("VALID".equals(result.status()) && !validMember(result.member())) {
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invalid member response");
                }
                attempts.finish(phone, lease, result.status());
                if (!"VALID".equals(result.status())) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                            "UNREGISTERED".equals(result.status()) ? "Account is not registered" : "Invalid credentials");
                }
                String agent = userAgent == null ? "" : userAgent;
                String lower = agent.toLowerCase(Locale.ROOT);
                String channel = lower.contains("mobile") || lower.contains("android") || lower.contains("iphone")
                        || lower.contains("ipad") ? "MOBILE" : "WEB";
                String device = agent.codePoints().limit(512).collect(StringBuilder::new,
                        StringBuilder::appendCodePoint, StringBuilder::append).toString();
                jdbc.update("""
                        INSERT INTO member_login_audit (id, member_id, login_time, login_channel, client_ip, device)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """, UUID.randomUUID().toString(), Long.parseLong(result.member().memberId()),
                        Timestamp.from(clock.instant()), channel, ip, device);
                return sessions.create(result.member(), channel);
            } finally {
                attempts.release(phone, lease);
            }
        } catch (DataAccessException | FeignException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Login dependency unavailable");
        }
    }

    private static boolean validMember(UserCredentialsClient.Member member) {
        try {
            return member != null && Long.parseLong(member.memberId()) > 0 && Long.parseLong(member.points()) >= 0
                    && member.membershipLevel() != null && !member.membershipLevel().isBlank();
        } catch (NumberFormatException failure) { return false; }
    }
}
