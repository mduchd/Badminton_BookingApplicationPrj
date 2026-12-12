package soa;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

class InternalSecurity {
    @Bean
    SecurityFilterChain internal(HttpSecurity http, @Value("${soa.key}") String key) throws Exception {
        if (key.length() < 32) throw new IllegalArgumentException("SOA_KEY quá ngắn");
        return http.csrf(c -> c.disable())
                .sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(c -> c.requestMatchers("/actuator/health").permitAll()
                        .anyRequest().access((auth, context) -> {
                            String value = context.getRequest().getHeader("X-Service-Key");
                            boolean allowed = value != null && MessageDigest.isEqual(
                                    key.getBytes(StandardCharsets.UTF_8), value.getBytes(StandardCharsets.UTF_8));
                            return new org.springframework.security.authorization.AuthorizationDecision(allowed);
                        })).build();
    }
}
