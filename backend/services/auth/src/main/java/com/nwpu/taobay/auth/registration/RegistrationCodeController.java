package com.nwpu.taobay.auth.registration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class RegistrationCodeController {
    private final RegistrationCodes codes;
    private final String token;

    public RegistrationCodeController(RegistrationCodes codes,
            @Value("${registration.service-token:}") String token) {
        this.codes = codes;
        this.token = token;
    }

    @PostMapping("/mall4cloud_auth/ua/sms/send")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@RequestBody SendRequest request) {
        codes.send(request.phone(), request.purpose());
    }

    // Outside the gateway's public route prefixes; also authenticated at the service itself.
    @PostMapping("/internal/registration-codes/consume")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void consume(@RequestHeader(value = "X-Registration-Service-Token", defaultValue = "") String supplied,
            @RequestBody ConsumeRequest request) {
        if (token.length() < 32 || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        codes.consume(request.phone(), request.purpose(), request.code());
    }

    public record SendRequest(String phone, String purpose) { }
    public record ConsumeRequest(String phone, String purpose, String code) {
        @Override public String toString() { return "ConsumeRequest[redacted]"; }
    }
}
