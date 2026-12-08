package com.nwpu.taobay.user.registration;

import com.nwpu.taobay.user.account.MemberAccounts;
import feign.FeignException;
import java.util.Locale;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class RegistrationController {
    private final MemberAccounts accounts;
    private final RegistrationAuthClient auth;
    private final LeafClient leaf;
    private final String token;
    private final String leafKey;

    public RegistrationController(MemberAccounts accounts, RegistrationAuthClient auth, LeafClient leaf,
            @Value("${registration.service-token:}") String token,
            @Value("${registration.leaf-key:}") String leafKey) {
        this.accounts = accounts;
        this.auth = auth;
        this.leaf = leaf;
        this.token = token;
        this.leafKey = leafKey;
    }

    @PostMapping("/mall4cloud_user/ua/user/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Registered register(@RequestBody Request request,
            @RequestHeader(value = "User-Agent", defaultValue = "") String userAgent) {
        try {
            MemberAccounts.validateRegistration(request.phone(), request.password());
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, failure.getMessage());
        }
        if (!Objects.equals(request.password(), request.confirmPassword())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Passwords do not match");
        }
        if (!request.agreementsAccepted()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Accept all registration agreements");
        }
        if (request.code() == null || !request.code().matches("[0-9]{6}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A six digit code is required");
        }
        if (token.length() < 32 || leafKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Registration is not configured");
        }
        try {
            if (accounts.exists(request.phone())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Phone already registered; please log in");
            }
            try {
                auth.consume(token, new RegistrationAuthClient.Code(request.phone(), "REGISTER", request.code()));
            } catch (FeignException failure) {
                if (failure.status() == 400) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid, expired or used code");
                }
                throw unavailable();
            }
            // Allocate only after all registration checks, including the one-time code, have passed.
            long id;
            try {
                String value = leaf.nextId(leafKey);
                id = Long.parseLong(value == null ? "" : value);
                if (id <= 0) throw new NumberFormatException();
            } catch (FeignException | NumberFormatException failure) {
                throw unavailable();
            }
            String agent = userAgent.toLowerCase(Locale.ROOT);
            String channel = "WEB";
            // User-Agent is a channel hint, never an authorization signal.
            if (agent.contains("mobile") || agent.contains("android") || agent.contains("iphone")
                    || agent.contains("ipad")) channel = "MOBILE";
            try {
                accounts.create(id, request.phone(), request.password(), channel);
            } catch (DuplicateKeyException failure) {
                if (accounts.exists(request.phone())) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Phone already registered; please log in");
                }
                throw unavailable(); // An ID collision is an infrastructure error, not a duplicate phone.
            }
            return new Registered(Long.toString(id), "LOGIN");
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Registration dependency unavailable; obtain a new code before retrying");
    }

    public record Request(String phone, String password, String confirmPassword, String code,
            boolean agreementsAccepted) {
        @Override public String toString() { return "RegistrationRequest[redacted]"; }
    }
    public record Registered(String memberId, String nextAction) { }
}
