package com.nwpu.taobay.user.login;

import com.nwpu.taobay.user.account.MemberAccounts;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class CredentialController {
    private final MemberAccounts accounts;
    private final String token;

    public CredentialController(MemberAccounts accounts, @Value("${login.service-token:}") String token) {
        this.accounts = accounts;
        this.token = token;
    }

    @PostMapping("/internal/member-credentials/verify")
    public ResponseEntity<Result> verify(
            @RequestHeader(value = "X-Login-Service-Token", defaultValue = "") String supplied,
            @RequestBody Credentials request) {
        if (token.length() < 32 || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (request.phone() == null || !request.phone().matches("1[3-9][0-9]{9}")
                || request.password() == null || request.password().isEmpty()
                || request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            var id = accounts.verifyPassword(request.phone(), request.password());
            Result result;
            if (id.isPresent()) {
                result = accounts.activeMember(id.getAsLong()).map(member -> new Result("VALID", member))
                        .orElseGet(() -> new Result("INVALID", null));
            } else {
                result = new Result(accounts.exists(request.phone()) ? "INVALID" : "UNREGISTERED", null);
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
        } catch (DataAccessException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    public record Credentials(String phone, String password) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }
    public record Result(String status, MemberAccounts.Member member) { }
}
