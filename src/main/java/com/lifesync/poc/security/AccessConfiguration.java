package com.lifesync.poc.security;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
public class AccessConfiguration {
    @Bean
    @ConditionalOnProperty(name="lifesync.access.enabled", havingValue="false", matchIfMissing=true)
    SecurityFilterChain localDemo(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(routes -> routes.anyRequest().permitAll()).build();
    }

    @Bean
    @ConditionalOnProperty(name="lifesync.access.enabled", havingValue="false", matchIfMissing=true)
    InMemoryUserDetailsManager localDemoAccounts() {
        return new InMemoryUserDetailsManager();
    }

    @Bean
    @Order(1)
    @ConditionalOnProperty(name="lifesync.access.enabled", havingValue="true")
    SecurityFilterChain graphService(HttpSecurity http) throws Exception {
        return http.securityMatcher("/mcp", "/mock-offers/api/offers")
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(routes -> routes.anyRequest().hasRole("GRAPH_SERVICE"))
            .httpBasic(Customizer.withDefaults()).build();
    }

    @Bean
    @Order(2)
    @ConditionalOnProperty(name="lifesync.access.enabled", havingValue="true")
    SecurityFilterChain authenticatedApp(HttpSecurity http) throws Exception {
        // Chat POSTs require JSON and the route-specific session conversation token.
        return http.csrf(csrf -> csrf.ignoringRequestMatchers(
                "/experience/chat", "/experience/question", "/experience/reset", "/customer-agent/chat",
                "/customer-agent/reset"))
            .sessionManagement(session -> session.sessionFixation(fixation -> fixation.newSession()))
            .authorizeHttpRequests(routes -> routes
                .requestMatchers("/sign-in", "/error", "/css/**", "/js/**", "/api/health", "/consent").permitAll()
                .requestMatchers("/customer-agent", "/customer-agent/**").access((authentication, context) -> {
                    var user = authentication.get();
                    var ids = context.getRequest().getParameterValues("customerId");
                    boolean customer = user.getAuthorities().stream().anyMatch(role -> role.getAuthority().equals("ROLE_CUSTOMER"));
                    return new AuthorizationDecision(customer && (ids == null
                        || Arrays.stream(ids).allMatch(user.getName()::equals)));
                })
                .anyRequest().hasRole("BANKER"))
            .formLogin(form -> form.loginPage("/sign-in").loginProcessingUrl("/sign-in")
                .successHandler((request, response, user) -> {
                    boolean customer = user.getAuthorities().stream().anyMatch(role -> role.getAuthority().equals("ROLE_CUSTOMER"));
                    response.sendRedirect(request.getContextPath() + (customer ? "/customer-agent" : "/experience"));
                }).permitAll())
            .build();
    }

    @Bean
    @ConditionalOnProperty(name="lifesync.access.enabled", havingValue="true")
    InMemoryUserDetailsManager accounts(
            @Value("${lifesync.access.banker-password-hash:}") String bankerHash,
            @Value("${lifesync.access.customer-id:}") String customerId,
            @Value("${lifesync.access.customer-password-hash:}") String customerHash,
            @Value("${lifesync.access.mcp-password:}") String mcpPassword) {
        if (!customerId.matches("[A-Za-z0-9_-]{1,64}") || "banker".equalsIgnoreCase(customerId)
                || "lifesync-mcp".equalsIgnoreCase(customerId) || !mcpPassword.matches("[!-~]{24,72}")
                || !bankerHash.matches("\\$2[aby]\\$[0-9]{2}\\$[./A-Za-z0-9]{53}")
                || !customerHash.matches("\\$2[aby]\\$[0-9]{2}\\$[./A-Za-z0-9]{53}")) {
            throw new IllegalStateException("Secure access requires two BCrypt password hashes, a customer ID, and an MCP secret of 24 to 72 ASCII characters.");
        }
        var encoder = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder();
        return new InMemoryUserDetailsManager(
            User.withUsername("banker").password("{bcrypt}" + bankerHash).roles("BANKER").build(),
            User.withUsername(customerId).password("{bcrypt}" + customerHash).roles("CUSTOMER").build(),
            User.withUsername("lifesync-mcp").password("{bcrypt}" + encoder.encode(mcpPassword)).roles("GRAPH_SERVICE").build());
    }
}
