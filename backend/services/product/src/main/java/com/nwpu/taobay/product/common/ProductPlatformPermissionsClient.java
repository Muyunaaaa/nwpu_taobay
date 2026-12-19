package com.nwpu.taobay.product.common;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.Map;

@FeignClient(name = "productPlatformPermissions", url = "${product.rbac-url:http://localhost:9102}")
public interface ProductPlatformPermissionsClient {
    @PostMapping("/internal/platform-permissions/check")
    JsonNode check(
            @RequestHeader("X-Login-Service-Token") String secret,
            @RequestBody Map<String, String> request);
}
