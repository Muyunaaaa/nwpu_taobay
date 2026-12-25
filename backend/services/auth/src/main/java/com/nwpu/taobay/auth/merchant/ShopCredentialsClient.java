package com.nwpu.taobay.auth.merchant;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "shop-credentials", url = "${login.multishop-url:http://localhost:9103}")
public interface ShopCredentialsClient {
    @PostMapping("/internal/shop-credentials/verify")
    JsonNode verify(@RequestHeader("X-Login-Service-Token") String secret, @RequestBody Credentials credentials);

    @PostMapping("/internal/shop-accounts/inspect")
    JsonNode inspect(@RequestHeader("X-Login-Service-Token") String secret, @RequestBody MerchantAccounts.Identity identity);

    record Credentials(String username, String password) {
        @Override public String toString() { return "ShopCredentials[redacted]"; }
    }
}
