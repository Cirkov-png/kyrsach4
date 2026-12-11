package by.bsuir.kyrsach4;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
class AuthController {
    static final String COOKIE = "kyrsach4_refresh";
    private static final String SESSION_REQUEST = "X-Session-Request";

    record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 72) String password,
            @NotBlank @Size(max = 120) String displayName) {}
    record LoginRequest(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 72) String password) {}
    record SessionResponse(String accessToken, ProfileController.UserResponse user) {}

    private final AuthService auth;
    private final boolean secureCookie;

    AuthController(AuthService auth, @Value("${app.security.secure-cookie}") boolean secureCookie) {
        this.auth = auth;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/register")
    ResponseEntity<SessionResponse> register(@Valid @RequestBody RegisterRequest request) {
        return session(HttpStatus.CREATED, auth.register(request.email(), request.password(), request.displayName()));
    }

    @PostMapping("/login")
    ResponseEntity<SessionResponse> login(@Valid @RequestBody LoginRequest request) {
        return session(HttpStatus.OK, auth.login(request.email(), request.password()));
    }

    @PostMapping("/refresh")
    ResponseEntity<SessionResponse> refresh(@CookieValue(name = COOKIE, required = false) String refreshToken,
                                           @RequestHeader(name = SESSION_REQUEST, required = false) String header) {
        checkSessionRequest(header);
        return session(HttpStatus.OK, auth.refresh(refreshToken));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String refreshToken,
                                @RequestHeader(name = SESSION_REQUEST, required = false) String header) {
        checkSessionRequest(header);
        auth.logout(refreshToken);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    private ResponseEntity<SessionResponse> session(HttpStatus status, AuthService.SessionResult result) {
        Duration ttl = Duration.between(Instant.now(), result.refreshExpiry());
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, cookie(result.refreshToken(), ttl.isNegative() ? Duration.ZERO : ttl))
                .body(result.response());
    }

    private String cookie(String value, Duration ttl) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookie).sameSite("Strict")
                .path("/api/auth").maxAge(ttl).build().toString();
    }

    private static void checkSessionRequest(String header) {
        if (!"1".equals(header)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Запрос управления сессией отклонён");
        }
    }
}
