package com.nwpu.taobay.rbac.permission;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.Map;

@FeignClient(name = "rbacAuth", url = "${login.auth-url}")
public interface AuthSessionsClient {
    @PostMapping("/internal/merchant-sessions/introspect")
    JsonNode inspect(
            @RequestHeader("X-Login-Service-Token") String secret,
            @RequestBody Map<String, String> input);
}
