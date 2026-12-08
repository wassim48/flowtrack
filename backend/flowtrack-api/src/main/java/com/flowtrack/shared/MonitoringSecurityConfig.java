package com.flowtrack.shared;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;

@Configuration(proxyBeanMethods = false)
@Profile("monitoring")
class MonitoringSecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain prometheusSecurity(HttpSecurity http,
            @Value("${flowtrack.monitoring.password}") String password) throws Exception {
        Assert.hasText(password, "Set FLOWTRACK_MONITORING_PASSWORD to enable monitoring");
        var encoder = new BCryptPasswordEncoder();
        var scraper = User.withUsername("prometheus")
                .password(encoder.encode(password))
                .roles("METRICS")
                .build();
        var provider = new DaoAuthenticationProvider(new InMemoryUserDetailsManager(scraper));
        provider.setPasswordEncoder(encoder);
        return http.securityMatcher(EndpointRequest.to("prometheus"))
                .authenticationManager(new ProviderManager(provider))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole("METRICS"))
                .httpBasic(Customizer.withDefaults())
                .build();
    }
}
