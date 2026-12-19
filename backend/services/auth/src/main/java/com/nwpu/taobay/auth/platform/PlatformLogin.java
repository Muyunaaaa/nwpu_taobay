package com.nwpu.taobay.auth.platform;

import cloud.tianai.captcha.application.vo.ImageCaptchaVO;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.auth.login.LoginAttempts;
import com.nwpu.taobay.auth.login.OpaqueSessions;
import com.nwpu.taobay.auth.merchant.SliderCaptcha;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;

@Service
public class PlatformLogin {
    private static final String PASSWORD_REALM = "platform:password-check";
    private static final String CAPTCHA_REALM = "platform:captcha-check";
    private final PlatformAccounts accounts;
    private final PlatformSessions sessions;
    private final LoginAttempts attempts;
    private final OpaqueSessions tickets;
    private final SliderCaptcha slider;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate auditTransaction;

    public PlatformLogin(
            PlatformAccounts accounts,
            PlatformSessions sessions,
            LoginAttempts attempts,
            OpaqueSessions tickets,
            SliderCaptcha slider,
            ObjectMapper json,
            JdbcTemplate jdbc,
            Clock clock,
            PlatformTransactionManager transactions) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.attempts = attempts;
        this.tickets = tickets;
        this.slider = slider;
        this.json = json;
        this.jdbc = jdbc;
        this.clock = clock;
        this.auditTransaction = new TransactionTemplate(transactions);
    }

    public Challenge begin(String username, String password, String ip, String userAgent) {
        if (!validUsername(username) || !validPassword(password)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Valid platform account fields required");
        }
        try {
            String lease = attempts.beginPlatform(username);
            try {
                var identity = accounts.verify(username, password);
                attempts.finishPlatform(
                        username, lease, identity.isPresent() ? "VALID" : "INVALID");
                if (identity.isEmpty()) throw unauthorized();
                String device =
                        userAgent == null
                                ? ""
                                : userAgent
                                        .codePoints()
                                        .limit(512)
                                        .collect(
                                                StringBuilder::new,
                                                StringBuilder::appendCodePoint,
                                                StringBuilder::append)
                                        .toString();
                var pending =
                        new Pending(
                                identity.orElseThrow(),
                                ip,
                                device,
                                clock.instant().getEpochSecond() + 120,
                                null);
                String token =
                        tickets.create(PASSWORD_REALM, json.writeValueAsString(pending), 120);
                return new Challenge("PLATFORM", "SLIDER", token, 120);
            } finally {
                attempts.releasePlatform(username, lease);
            }
        } catch (DataAccessException | JsonProcessingException failure) {
            throw unavailable();
        }
    }

    public Captcha get(String loginTicket) {
        try {
            var pending = consume(PASSWORD_REALM, loginTicket);
            if (!accounts.active(pending.identity())) throw unauthorized();
            var captcha = slider.generate();
            if (captcha.getId() == null || captcha.getId().isBlank()) throw unavailable();
            var verification =
                    new Pending(
                            pending.identity(),
                            pending.ip(),
                            pending.device(),
                            pending.expiresAt(),
                            captcha.getId());
            long seconds = remaining(pending);
            String token =
                    tickets.create(CAPTCHA_REALM, json.writeValueAsString(verification), seconds);
            return new Captcha(token, seconds, captcha);
        } catch (DataAccessException | JsonProcessingException | IllegalStateException failure) {
            throw unavailable();
        }
    }

    public PlatformSessions.Token check(String verificationTicket, JsonNode track) {
        try {
            var pending = consume(CAPTCHA_REALM, verificationTicket);
            if (!slider.verify(pending.captchaId(), track)) throw unauthorized();
            if (!accounts.active(pending.identity())) throw unauthorized();
            remaining(pending);
            // Commit the audit before issuing a Redis session, but roll back if the deadline passes
            // during the write.
            auditTransaction.executeWithoutResult(
                    status -> {
                        jdbc.update(
                                """
INSERT INTO platform_login_audit (id, staff_id, credential_version, login_time, client_ip, device)
VALUES (?, ?, ?, ?, ?, ?)
""",
                                UUID.randomUUID().toString(),
                                Long.parseLong(pending.identity().staffId()),
                                Long.parseLong(pending.identity().credentialVersion()),
                                Timestamp.from(clock.instant()),
                                pending.ip(),
                                pending.device());
                        remaining(pending);
                    });
            return sessions.create(pending.identity());
        } catch (DataAccessException
                | JsonProcessingException
                | IllegalStateException
                | TransactionException failure) {
            throw unavailable();
        }
    }

    private Pending consume(String realm, String token) throws JsonProcessingException {
        try {
            var pending = json.readValue(tickets.consume(realm, token), Pending.class);
            if (pending == null || pending.identity() == null) throw unavailable();
            remaining(pending);
            return pending;
        } catch (BadOpaqueTokenException invalid) {
            throw unauthorized();
        }
    }

    private long remaining(Pending pending) {
        long remaining = pending.expiresAt() - clock.instant().getEpochSecond();
        if (remaining <= 0) throw unauthorized();
        return remaining;
    }

    private static boolean validUsername(String value) {
        return value != null && value.matches("[A-Za-z0-9_]{4,16}") && !value.matches("[0-9]+");
    }

    private static boolean validPassword(String value) {
        return value != null
                && value.codePointCount(0, value.length()) >= 6
                && value.codePointCount(0, value.length()) <= 16;
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Invalid, expired or already used platform challenge");
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Platform login unavailable");
    }

    public record Pending(
            PlatformAccounts.Identity identity,
            String ip,
            String device,
            long expiresAt,
            String captchaId) {
        @Override
        public String toString() {
            return "PlatformLoginPending[redacted]";
        }
    }

    public record Challenge(
            String actorType, String nextAction, String loginTicket, long expiresIn) {
        @Override
        public String toString() {
            return "PlatformChallenge[redacted]";
        }
    }

    public record Captcha(String verificationTicket, long expiresIn, ImageCaptchaVO captcha) {
        @Override
        public String toString() {
            return "PlatformCaptcha[redacted]";
        }
    }
}
