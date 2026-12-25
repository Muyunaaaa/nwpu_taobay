package com.nwpu.taobay.auth.login;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.auth.merchant.MerchantCaptchaController;
import com.nwpu.taobay.auth.merchant.MerchantLogin;
import com.nwpu.taobay.auth.merchant.MerchantSessions;
import com.nwpu.taobay.auth.platform.PlatformLogin;
import com.nwpu.taobay.auth.platform.PlatformSessions;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class LoginController {
    private final LoginService login;
    private final LoginSessions sessions;

    private final PlatformLogin platformLogin;
    private final PlatformSessions platformSessions;
    private final MerchantLogin merchantLogin;
    private final MerchantSessions merchantSessions;

    public LoginController(LoginService login, LoginSessions sessions, MerchantLogin merchantLogin, MerchantSessions merchantSessions, PlatformLogin platformLogin, PlatformSessions platformSessions) {
        this.platformLogin = platformLogin;
        this.platformSessions = platformSessions;
        this.login = login;
        this.sessions = sessions;
        this.merchantLogin = merchantLogin;
        this.merchantSessions = merchantSessions;
    }

    @PostMapping("/mall4cloud_auth/ua/login")
    public Object login(@RequestBody JsonNode body, HttpServletRequest request) {
        String actorType = body.has("actorType") ? MerchantCaptchaController.text(body, "actorType") : "MEMBER";
        String password = MerchantCaptchaController.text(body, "password");
        if ("PLATFORM".equals(actorType) && !body.has("phone")) {
            return platformLogin.begin(MerchantCaptchaController.text(body, "username"), password,
                    request.getRemoteAddr(), request.getHeader("User-Agent"));
        }
        if ("MERCHANT".equals(actorType) && !body.has("phone")) {
            return merchantLogin.begin(MerchantCaptchaController.text(body, "username"), password,
                    request.getRemoteAddr(), request.getHeader("User-Agent"));
        }
        if ("MEMBER".equals(actorType) && !body.has("username")) {
            return login.login(MerchantCaptchaController.text(body, "phone"), password,
                    request.getRemoteAddr(), request.getHeader("User-Agent"));
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Explicit supported account type required");
    }

    @GetMapping("/mall4cloud_auth/a/session")
    public Object session(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal) {
        if (PlatformSessions.isPlatform(principal)) return PlatformSessions.view(principal);
        return MerchantSessions.isMerchant(principal) ? MerchantSessions.view(principal) : LoginSessions.view(principal);
    }

    @PostMapping("/mall4cloud_auth/ua/token/refresh")
    public Object refresh(BearerTokenAuthentication authentication,
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal) {
        try {
            if (PlatformSessions.isPlatform(principal)) return platformSessions.refresh(authentication.getToken().getTokenValue(), principal);
            return MerchantSessions.isMerchant(principal)
                    ? merchantSessions.refresh(authentication.getToken().getTokenValue(), principal)
                    : sessions.refresh(authentication.getToken().getTokenValue(), principal);
        } catch (DataAccessException failure) { throw unavailable(); }
    }

    @PostMapping("/mall4cloud_auth/ua/login_out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal) {
        try {
            if (PlatformSessions.isPlatform(principal)) platformSessions.revoke(principal);
            else if (MerchantSessions.isMerchant(principal)) merchantSessions.revoke(principal);
            else sessions.revoke(principal);
        }
        catch (DataAccessException failure) { throw unavailable(); }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Session storage unavailable");
    }

}
