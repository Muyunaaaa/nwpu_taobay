package com.nwpu.taobay.auth.registration;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "registrationSms", url = "${registration.biz-url:http://localhost:9000}")
public interface BizSmsClient {
    @PostMapping("/internal/sms/registration")
    void send(@RequestHeader("X-Registration-Service-Token") String token, @RequestBody Message message);

    record Message(String phone, String code, int validForSeconds) {
        @Override public String toString() { return "Message[redacted]"; }
    }
}
