package com.nwpu.taobay.auth.login;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "memberCredentials", url = "${login.user-url:http://localhost:9105}")
public interface UserCredentialsClient {
    @PostMapping("/internal/member-credentials/verify")
    Result verify(@RequestHeader("X-Login-Service-Token") String token, @RequestBody Credentials request);

    record Credentials(String phone, String password) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }
    record Member(String memberId, String membershipLevel, String points) { }
    record Result(String status, Member member) { }
}
