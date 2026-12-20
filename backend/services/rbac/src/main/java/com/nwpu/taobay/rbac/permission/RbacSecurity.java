package com.nwpu.taobay.rbac.permission;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class RbacSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        // Business controllers validate merchant bearer tokens through auth on every request.
        return http.csrf(c -> c.disable())
                .httpBasic(c -> c.disable())
                .formLogin(c -> c.disable())
                .authorizeHttpRequests(
                        c ->
                                c.dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR)
                                        .permitAll()
                                        .requestMatchers(
                                                "/actuator/health",
                                                "/mall4cloud_rbac/**",
                                                "/internal/merchant-permissions/check",
                                                "/internal/platform-permissions/check",
                                                "/internal/platform-staff/cleanup")
                                        .permitAll()
                                        .anyRequest()
                                        .denyAll())
                .build();
    }
}
