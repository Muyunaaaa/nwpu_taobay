package com.nwpu.taobay.auth.login;

import java.time.Clock;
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
    SecurityFilterChain authSecurity(HttpSecurity http, LoginSessions sessions) throws Exception {
        AuthenticationEntryPoint entry = (request, response, failure) -> {
            boolean unavailable = failure instanceof AuthenticationServiceException;
            response.setStatus(unavailable ? 503 : 401);
            response.setContentType("application/problem+json");
            if (!unavailable) response.setHeader("WWW-Authenticate", "Bearer");
            response.getWriter().write(unavailable
                    ? "{\"status\":503,\"detail\":\"Session storage unavailable\"}"
                    : "{\"status\":401,\"detail\":\"Valid bearer token required\"}");
        };
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(access -> access
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/mall4cloud_auth/ua/login",
                                "/mall4cloud_auth/ua/sms/send", "/internal/registration-codes/consume",
                                "/internal/member-sessions/introspect").permitAll()
                        .requestMatchers(HttpMethod.GET, "/mall4cloud_auth/a/session").hasRole("MEMBER")
                        .requestMatchers(HttpMethod.POST, "/mall4cloud_auth/ua/token/refresh",
                                "/mall4cloud_auth/ua/login_out").hasRole("MEMBER")
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entry))
                .oauth2ResourceServer(server -> server.opaqueToken(opaque -> opaque.introspector(sessions))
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
