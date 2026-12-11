package by.bsuir.kyrsach4;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
class SessionTokens {
    static final String ISSUER = "kyrsach4";
    static final String AUDIENCE = "kyrsach4-api";
    static final Duration ACCESS_TTL = Duration.ofMinutes(15);
    static final Duration SESSION_TTL = Duration.ofDays(7);
    private final SecureRandom random = new SecureRandom();
    private final JwtEncoder encoder;

    SessionTokens(JwtEncoder encoder) {
        this.encoder = encoder;
    }

    String accessToken(UserAccount user, RefreshSession session, Instant now) {
        Instant expiry = now.plus(ACCESS_TTL);
        if (session.expiresAt.isBefore(expiry)) {
            expiry = session.expiresAt;
        }
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .audience(java.util.List.of(AUDIENCE))
                .subject(user.id.toString())
                .claim("sid", session.id.toString())
                .issuedAt(now)
                .expiresAt(expiry)
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    String newRefreshToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    String hashRefreshToken(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    boolean validRefreshFormat(String value) {
        return value != null && value.length() == 43 && value.matches("[A-Za-z0-9_-]+");
    }
}
