package com.nwpu.taobay.user.security;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "memberSessions", url = "${login.auth-url:http://localhost:9101}")
public interface AuthSessionsClient {
    @PostMapping("/internal/member-sessions/introspect")
    Inspection inspect(@RequestHeader("X-Login-Service-Token") String serviceToken, @RequestBody Token token);

    record Token(String token) {
        @Override public String toString() { return "SessionToken[redacted]"; }
    }
    record Inspection(Boolean active, String memberId) {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static Inspection from(JsonNode body) {
            JsonNode active = body.path("active");
            return new Inspection(active.isBoolean() ? active.booleanValue() : null,
                    body.path("memberId").textValue());
        }
    }
}
