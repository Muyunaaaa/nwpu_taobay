package com.nwpu.taobay.user.registration;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "registrationAuth", url = "${registration.auth-url:http://localhost:9101}")
public interface RegistrationAuthClient {
    @PostMapping("/internal/registration-codes/consume")
    void consume(@RequestHeader("X-Registration-Service-Token") String token, @RequestBody Code request);

    record Code(String phone, String purpose, String code) {
        @Override public String toString() { return "Code[redacted]"; }
    }
}
