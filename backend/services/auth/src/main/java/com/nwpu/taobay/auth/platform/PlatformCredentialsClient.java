package com.nwpu.taobay.auth.platform;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "platform-accounts", url = "${login.platform-url:http://localhost:9112}")
public interface PlatformCredentialsClient {
    @PostMapping("/internal/platform-accounts/verify")
    JsonNode verify(
            @RequestHeader("X-Login-Service-Token") String secret,
            @RequestBody Credentials credentials);

    @PostMapping("/internal/platform-accounts/inspect")
    JsonNode inspect(
            @RequestHeader("X-Login-Service-Token") String secret,
            @RequestBody PlatformAccounts.Identity identity);

    record Credentials(String username, String password) {
        @Override
        public String toString() {
            return "PlatformCredentials[redacted]";
        }
    }
}
