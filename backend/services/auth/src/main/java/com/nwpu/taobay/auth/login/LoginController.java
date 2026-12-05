package com.nwpu.taobay.auth.login;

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

    public LoginController(LoginService login, LoginSessions sessions) {
        this.login = login;
        this.sessions = sessions;
    }

    @PostMapping("/mall4cloud_auth/ua/login")
    public LoginSessions.Token login(@RequestBody Credentials credentials, HttpServletRequest request) {
        return login.login(credentials.phone(), credentials.password(), request.getRemoteAddr(), request.getHeader("User-Agent"));
    }

    @GetMapping("/mall4cloud_auth/a/session")
    public LoginSessions.View session(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal) {
        return LoginSessions.view(principal);
    }

    @PostMapping("/mall4cloud_auth/ua/token/refresh")
    public LoginSessions.Token refresh(BearerTokenAuthentication authentication,
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal) {
        try {
            return sessions.refresh(authentication.getToken().getTokenValue(), principal);
        } catch (DataAccessException failure) { throw unavailable(); }
    }

    @PostMapping("/mall4cloud_auth/ua/login_out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal) {
        try { sessions.revoke(principal); }
        catch (DataAccessException failure) { throw unavailable(); }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Session storage unavailable");
    }

    public record Credentials(String phone, String password) {
        @Override public String toString() { return "LoginCredentials[redacted]"; }
    }
}
