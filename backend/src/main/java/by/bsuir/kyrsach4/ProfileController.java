package by.bsuir.kyrsach4;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/me")
class ProfileController {
    record ProfileRequest(@NotBlank @Size(max = 120) String displayName) {}

    record UserResponse(UUID id, String email, String displayName, List<String> roles) {
        static UserResponse from(UserAccount user) {
            return new UserResponse(
                    user.id,
                    user.email,
                    user.displayName,
                    user.roles.stream().map(ApplicationRole::code).sorted().toList());
        }
    }

    private final ProfileService profiles;
    private final AccountDeletionService deletion;
    private final boolean secureCookie;

    ProfileController(
            ProfileService profiles,
            AccountDeletionService deletion,
            @org.springframework.beans.factory.annotation.Value("${app.security.secure-cookie}")
                    boolean secureCookie) {
        this.profiles = profiles;
        this.deletion = deletion;
        this.secureCookie = secureCookie;
    }

    @GetMapping
    UserResponse profile(JwtAuthenticationToken principal) {
        return profiles.profile(UUID.fromString(principal.getName()));
    }

    @PatchMapping
    UserResponse update(
            JwtAuthenticationToken principal, @Valid @RequestBody ProfileRequest request) {
        return profiles.update(UUID.fromString(principal.getName()), request.displayName());
    }

    record DeleteRequest(@NotBlank @Size(max = 72) String password) {}

    @DeleteMapping
    org.springframework.http.ResponseEntity<Void> delete(
            JwtAuthenticationToken principal, @Valid @RequestBody DeleteRequest request) {
        deletion.delete(UUID.fromString(principal.getName()), request.password());
        String cookie =
                org.springframework.http.ResponseCookie.from(AuthController.COOKIE, "")
                        .httpOnly(true)
                        .secure(secureCookie)
                        .sameSite("Strict")
                        .path("/api/auth")
                        .maxAge(0)
                        .build()
                        .toString();
        return org.springframework.http.ResponseEntity.noContent()
                .header("Set-Cookie", cookie)
                .build();
    }
}
