package com.nwpu.taobay.user.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class MemberSecurity {
    @Bean
    SecurityFilterChain memberFilterChain(HttpSecurity http, MemberTokenIntrospector introspector) throws Exception {
        AuthenticationEntryPoint entry = (request, response, failure) -> {
            boolean unavailable = failure instanceof AuthenticationServiceException;
            response.setStatus(unavailable ? 503 : 401);
            response.setContentType("application/problem+json");
            if (!unavailable) response.setHeader("WWW-Authenticate", "Bearer");
            response.getWriter().write(unavailable
                    ? "{\"status\":503,\"detail\":\"Member authentication unavailable\"}"
                    : "{\"status\":401,\"detail\":\"Valid member bearer token required\"}");
        };
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(access -> access
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/mall4cloud_user/area/list",
                                "/mall4cloud_user/area/list_by_pid").permitAll()
                        .requestMatchers(HttpMethod.POST, "/mall4cloud_user/ua/user/register",
                                "/internal/member-credentials/verify").permitAll()
                        .requestMatchers("/mall4cloud_user/a/**", "/mall4cloud_user/user_addr",
                                "/mall4cloud_user/user_addr/**").hasRole("MEMBER")
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entry)
                        .accessDeniedHandler((request, response, failure) -> {
                            response.setStatus(403);
                            response.setContentType("application/problem+json");
                            response.getWriter().write("{\"status\":403,\"detail\":\"Access denied\"}");
                        }))
                .oauth2ResourceServer(server -> server.opaqueToken(opaque -> opaque.introspector(introspector))
                        .authenticationEntryPoint(entry)
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            @Override
                            public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                                filter.setAuthenticationFailureHandler((request, response, failure) ->
                                        entry.commence(request, response, failure));
                                return filter;
                            }
                        }))
                .build();
    }
}
