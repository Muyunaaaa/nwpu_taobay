package com.nwpu.taobay.rbac.cleanup;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.Map;

@FeignClient(name = "platformStaffExistence", url = "${PLATFORM_URL:http://localhost:9112}")
public interface PlatformStaffExistenceClient {
    @PostMapping("/internal/platform-staff/exists")
    JsonNode exists(
            @RequestHeader("X-Login-Service-Token") String secret,
            @RequestBody Map<String, String> request);
}
