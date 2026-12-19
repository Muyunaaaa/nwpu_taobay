package com.nwpu.taobay.auth.merchant;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MerchantCaptchaController {
    private final MerchantLogin login;
    public MerchantCaptchaController(MerchantLogin login) { this.login = login; }

    @PostMapping("/mall4cloud_auth/ua/captcha/get")
    public MerchantLogin.Captcha get(@RequestBody JsonNode body) {
        return login.get(text(body, "loginTicket"));
    }

    @PostMapping("/mall4cloud_auth/ua/captcha/check")
    public MerchantSessions.Token check(@RequestBody JsonNode body) {
        if (!body.path("track").isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return login.check(text(body, "verificationTicket"), body.path("track"));
    }

    public static String text(JsonNode body, String field) {
        if (!body.path(field).isTextual()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return body.path(field).textValue();
    }
}
