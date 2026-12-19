package com.nwpu.taobay.auth.login;

import java.time.Clock;
import com.nwpu.taobay.auth.merchant.MerchantSessions;
import com.nwpu.taobay.auth.platform.PlatformSessions;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;

@Configuration
public class LoginSecurity {
    @Bean
    Clock loginClock() { return Clock.systemUTC(); }

    @Bean
    SecurityFilterChain authSecurity(HttpSecurity http, LoginSessions sessions, MerchantSessions merchants, PlatformSessions platforms) throws Exception {
        AuthenticationEntryPoint entry = (request, response, failure) -> {
            boolean unavailable = failure instanceof AuthenticationServiceException;
            response.setStatus(unavailable ? 503 : 401);
            response.setContentType("application/problem+json");
            if (!unavailable) response.setHeader("WWW-Authenticate", "Bearer");
            response.getWriter().write(unavailable
                    ? "{\"status\":503,\"detail\":\"Session storage unavailable\"}"
                    : "{\"status\":401,\"detail\":\"Valid bearer token required\"}");
        };
        OpaqueTokenIntrospector realms = token -> {
            try { return sessions.introspect(token); }
            catch (BadOpaqueTokenException invalidMember) {
                try { return merchants.introspect(token); }
                catch (BadOpaqueTokenException invalidMerchant) { return platforms.introspect(token); }
            }
        };
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(access -> access
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/mall4cloud_auth/ua/login",
                                "/mall4cloud_auth/ua/sms/send", "/internal/registration-codes/consume",
                                "/internal/platform-sessions/introspect", "/internal/member-sessions/introspect", "/internal/merchant-sessions/introspect",
                                "/mall4cloud_auth/ua/captcha/get", "/mall4cloud_auth/ua/captcha/check").permitAll()
                        .requestMatchers(HttpMethod.GET, "/mall4cloud_auth/a/session").hasAnyRole("MEMBER", "MERCHANT", "PLATFORM")
                        .requestMatchers(HttpMethod.POST, "/mall4cloud_auth/ua/token/refresh",
                                "/mall4cloud_auth/ua/login_out").hasAnyRole("MEMBER", "MERCHANT", "PLATFORM")
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entry))
                .oauth2ResourceServer(server -> server.opaqueToken(opaque -> opaque.introspector(realms))
                        .authenticationEntryPoint(entry)
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            @Override
                            public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                                // The default failure handler rethrows service failures as HTTP 500.
                                filter.setAuthenticationFailureHandler((request, response, failure) ->
                                        entry.commence(request, response, failure));
                                return filter;
                            }
                        }))
                .build();
    }
}
