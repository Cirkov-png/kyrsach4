package by.bsuir.kyrsach4;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecretKey jwtKey(@Value("${app.security.jwt-secret}") String secret) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("JWT_SECRET must contain a Base64-encoded key", ex);
        }
        if (decoded.length < 32) {
            throw new IllegalStateException("JWT_SECRET must contain at least 32 random bytes encoded in Base64");
        }
        return new SecretKeySpec(decoded, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey secret) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(secret));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey secret) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(secret).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(SessionTokens.ISSUER), token ->
                token.getAudience() != null && token.getAudience().contains(SessionTokens.AUDIENCE)
                        && token.getExpiresAt() != null
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
        return decoder;
    }

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, SessionRepository sessions) throws Exception {
        var bearer = new DefaultBearerTokenResolver();
        return http
                // Resource operations use bearer headers. Cookie-authenticated mutations check a same-origin custom header.
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login",
                                "/api/auth/refresh", "/api/auth/logout").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) -> writeError(res, 401, "Требуется вход в систему"))
                        .accessDeniedHandler((req, res, ex) -> writeError(res, 403, "Недостаточно прав")))
                .oauth2ResourceServer(resource -> resource
                        .bearerTokenResolver(request -> request.getServletPath().startsWith("/api/auth/")
                                ? null : bearer.resolve(request))
                        .authenticationEntryPoint((req, res, ex) -> writeError(res, 401, "Сессия недействительна"))
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(token -> {
                            UUID userId;
                            UUID sessionId;
                            try {
                                userId = UUID.fromString(token.getSubject());
                                sessionId = UUID.fromString(token.getClaimAsString("sid"));
                            } catch (IllegalArgumentException | NullPointerException ex) {
                                throw new BadCredentialsException("Invalid session claims", ex);
                            }
                            UserAccount user = sessions.findActiveUser(sessionId, userId, Instant.now())
                                    .orElseThrow(() -> new BadCredentialsException("Inactive session"));
                            var roles = user.roles.stream()
                                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role.code()))
                                    .toList();
                            return new JwtAuthenticationToken(token, roles, userId.toString());
                        })))
                .build();
    }

    private static void writeError(HttpServletResponse response, int status, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"detail\":\"" + detail + "\"}");
    }
}
