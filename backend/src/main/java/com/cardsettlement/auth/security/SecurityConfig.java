package com.cardsettlement.auth.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final SecurityErrorHandler securityErrorHandler;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter, SecurityErrorHandler securityErrorHandler) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.securityErrorHandler = securityErrorHandler;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(securityErrorHandler)
                        .accessDeniedHandler(securityErrorHandler))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        // 배포 스크립트가 토큰 없이 DB 포함 기동 확인. 외부에서는 nginx가 /actuator/ 차단
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers(
                                "/api/journal-entries/**",
                                "/api/closings/**",
                                "/api/reconciliations/**",
                                "/api/transfers/**",
                                "/api/budgets/**",
                                "/api/budget-transfers/**",
                                "/api/erp-outbox/**"
                        ).hasRole("FINANCE")
                        .requestMatchers("/api/approvals/**").hasRole("APPROVER")
                        .requestMatchers(HttpMethod.POST, "/api/claims/*/approve", "/api/claims/*/reject").hasRole("APPROVER")
                        .requestMatchers(HttpMethod.GET,
                                "/api/account-codes",
                                "/api/departments",
                                "/api/card-transactions/my",
                                "/api/claims/my",
                                "/api/claims/approver-preview",
                                "/api/home/summary"
                        ).hasRole("EMPLOYEE")
                        .requestMatchers(HttpMethod.POST, "/api/claims", "/api/claims/*/submit").hasRole("EMPLOYEE")
                        .requestMatchers(HttpMethod.PUT, "/api/claims/*").hasRole("EMPLOYEE")
                        .requestMatchers(HttpMethod.DELETE, "/api/claims/*").hasRole("EMPLOYEE")
                        .anyRequest().authenticated())
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
