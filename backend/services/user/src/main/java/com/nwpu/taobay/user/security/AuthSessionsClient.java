package com.nwpu.taobay.user.security;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "memberSessions", url = "${login.auth-url:http://localhost:9101}")
public interface AuthSessionsClient {
    @PostMapping("/internal/member-sessions/introspect")
    Inspection inspect(@RequestHeader("X-Login-Service-Token") String serviceToken, @RequestBody Token token);

    record Token(String token) {
        @Override public String toString() { return "SessionToken[redacted]"; }
    }
    record Inspection(Boolean active, String memberId) { }
}
