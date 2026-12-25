package com.nwpu.taobay.auth.merchant;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.auth.platform.PlatformLogin;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MerchantCaptchaController {
    private final MerchantLogin login;
    private final PlatformLogin platform;
    public MerchantCaptchaController(MerchantLogin login, PlatformLogin platform) { this.login = login; this.platform = platform; }
    private static boolean platform(JsonNode body) {
        String actor = body.has("actorType") ? text(body, "actorType") : "MERCHANT";
        if (!actor.equals("MERCHANT") && !actor.equals("PLATFORM")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return actor.equals("PLATFORM");
    }

    @PostMapping("/mall4cloud_auth/ua/captcha/get")
    public Object get(@RequestBody JsonNode body) {
        return platform(body) ? platform.get(text(body, "loginTicket")) : login.get(text(body, "loginTicket"));
    }

    @PostMapping("/mall4cloud_auth/ua/captcha/check")
    public Object check(@RequestBody JsonNode body) {
        if (!body.path("track").isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return platform(body) ? platform.check(text(body, "verificationTicket"), body.path("track"))
                : login.check(text(body, "verificationTicket"), body.path("track"));
    }

    public static String text(JsonNode body, String field) {
        if (!body.path(field).isTextual()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return body.path(field).textValue();
    }
}
