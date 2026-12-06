package com.nwpu.taobay.biz.sms;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class RegistrationSmsController {
    private final ObjectProvider<RegistrationSmsSender> senders;
    private final String token;

    public RegistrationSmsController(ObjectProvider<RegistrationSmsSender> senders,
            @Value("${registration.service-token:}") String token) {
        this.senders = senders;
        this.token = token;
    }

    @PostMapping("/internal/sms/registration")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@RequestHeader(value = "X-Registration-Service-Token", defaultValue = "") String supplied,
            @RequestBody Message message) {
        if (token.length() < 32 || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (message.phone() == null || !message.phone().matches("1[3-9][0-9]{9}")
                || message.code() == null || !message.code().matches("[0-9]{6}")
                || message.validForSeconds() != 600) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        RegistrationSmsSender sender = senders.getIfAvailable();
        if (sender == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "SMS provider is not configured");
        }
        try {
            sender.send(message.phone(), message.code(), message.validForSeconds());
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "SMS delivery unavailable");
        }
    }

    public record Message(String phone, String code, int validForSeconds) {
        @Override public String toString() { return "Message[redacted]"; }
    }
}
