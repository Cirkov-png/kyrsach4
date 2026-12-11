package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.ConsentPreference.Purpose;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.analysis.enabled=false")
@ActiveProfiles("local")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "KYRSACH_INTEGRATION_TESTS", matches = "true")
class AccountFlowTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired ConsentService consents;
    @Autowired PasswordEncoder bcrypt;

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void requestTraceUsesServerIdAndOmitsCredentialsQueryAndUserPath(CapturedOutput output) throws Exception {
        String privateValue = "private-canary-" + UUID.randomUUID();
        var result = http.perform(get("/api/me?profile=" + privateValue)
                        .header("X-Request-ID", privateValue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + privateValue)
                        .cookie(new Cookie("refresh_token", privateValue)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("X-Request-ID"))
                .andReturn();
        String requestId = result.getResponse().getHeader("X-Request-ID");
        assertThat(UUID.fromString(requestId).toString()).isEqualTo(requestId);
        assertThat(output.getOut()).contains("event=http_request", "request=" + requestId, "status=401");
        assertThat(output.getAll()).doesNotContain(privateValue);
    }

    @Test
    void registersLogsInRotatesRefreshAndRevokesTheSessionOnLogout() throws Exception {
        String email = newEmail();
        String password = UUID.randomUUID().toString();
        String registerBody = body(Map.of("email", email, "password", password, "displayName", "Тест"));
        http.perform(get("/api/me")).andExpect(status().isUnauthorized());
        MvcResult registration = http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.roles[0]").value("USER"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Strict")))
                .andReturn();
        String storedHash = db.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(bcrypt.matches(password, storedHash)).isTrue();
        assertThat(storedHash).startsWith("$2a$12$");
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody))
                .andExpect(status().isConflict());

        http.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("email", email, "password", "wrong password"))))
                .andExpect(status().isUnauthorized());
        MvcResult login = http.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn();

        Cookie initial = cookie(login);
        http.perform(post("/api/auth/refresh").cookie(initial)).andExpect(status().isForbidden());
        MvcResult rotation = refresh(initial).andExpect(status().isOk()).andReturn();
        Cookie updated = cookie(rotation);
        assertThat(updated.getValue()).isNotEqualTo(initial.getValue());
        refresh(initial).andExpect(status().isUnauthorized());

        String jwt = access(rotation);
        http.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, jwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));
        http.perform(post("/api/auth/logout").header("X-Session-Request", "1").cookie(updated))
                .andExpect(status().isNoContent()).andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));
        refresh(updated).andExpect(status().isUnauthorized());
        http.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, jwt)).andExpect(status().isUnauthorized());

        http.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, access(registration)))
                .andExpect(status().isOk());
    }

    @Test
    void isolatesProfilesAndConsentAndAuditsChangesBehindAdministratorRole() throws Exception {
        MvcResult first = register();
        MvcResult second = register();
        UUID firstId = userId(first);
        String firstAccess = access(first);
        String secondAccess = access(second);
        http.perform(patch("/api/me").header(HttpHeaders.AUTHORIZATION, firstAccess)
                        .contentType(MediaType.APPLICATION_JSON).content(body(Map.of("displayName", "Новое имя"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Новое имя"));
        http.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, secondAccess))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Тест"));

        assertConsentForbidden(firstId, Purpose.DATA_ANALYSIS);
        http.perform(get("/api/consents").header(HttpHeaders.AUTHORIZATION, firstAccess))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].granted").value(false));
        updateConsent(firstAccess, true).andExpect(status().isOk()).andExpect(jsonPath("$.granted").value(true))
                .andExpect(jsonPath("$.policyVersion").value("1.0"));
        consents.requireGranted(firstId, Purpose.DATA_ANALYSIS);
        updateConsent(firstAccess, true).andExpect(status().isOk());
        assertConsentForbidden(firstId, Purpose.EXTERNAL_DATA_IMPORT);
        assertConsentForbidden(userId(second), Purpose.DATA_ANALYSIS);
        updateConsent(firstAccess, false).andExpect(status().isOk()).andExpect(jsonPath("$.granted").value(false));
        assertConsentForbidden(firstId, Purpose.DATA_ANALYSIS);

        int changes = db.queryForObject("""
                SELECT count(*) FROM audit_events WHERE actor_id = ? AND action IN ('CONSENT_GRANTED','CONSENT_REVOKED')
                """, Integer.class, firstId);
        assertThat(changes).isEqualTo(2);

        http.perform(get("/api/admin/audit").header(HttpHeaders.AUTHORIZATION, firstAccess))
                .andExpect(status().isForbidden());
        db.update("INSERT INTO user_roles (user_id, role_code) VALUES (?, 'ADMIN')", userId(second));
        http.perform(get("/api/admin/audit").header(HttpHeaders.AUTHORIZATION, secondAccess))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].action").exists());
    }

    @Test
    void validatesPasswordByteLimitAndRequiresBooleanConsent() throws Exception {
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body(Map.of(
                        "email", newEmail(), "password", "я".repeat(37), "displayName", "Тест"))))
                .andExpect(status().isBadRequest());
        String jwt = access(register());
        http.perform(put("/api/consents/DATA_ANALYSIS").header(HttpHeaders.AUTHORIZATION, jwt)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void restrictsTechnicalMetricsToAdministrator() throws Exception {
        MvcResult ordinary=register();
        MvcResult admin=register();
        try {
            http.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
            http.perform(get("/actuator/metrics/jvm.memory.used")).andExpect(status().isUnauthorized());
            http.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION,access(ordinary)))
                    .andExpect(status().isForbidden());
            http.perform(get("/actuator/metrics/jvm.memory.used").header(HttpHeaders.AUTHORIZATION,access(ordinary)))
                    .andExpect(status().isForbidden());
            db.update("INSERT INTO user_roles(user_id,role_code) VALUES (?,'ADMIN')",userId(admin));
            http.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION,access(admin)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.names",org.hamcrest.Matchers.hasItem("jvm.memory.used")));
            http.perform(get("/actuator/metrics/jvm.memory.used").header(HttpHeaders.AUTHORIZATION,access(admin)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("jvm.memory.used"))
                    .andExpect(jsonPath("$.measurements[0].value").isNumber());
        } finally {
            db.update("DELETE FROM users WHERE id=?",userId(ordinary));
            db.update("DELETE FROM users WHERE id=?",userId(admin));
        }
    }

    private MvcResult register() throws Exception {
        return http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("email", newEmail(), "password", UUID.randomUUID().toString(), "displayName", "Тест"))))
                .andExpect(status().isCreated()).andReturn();
    }

    private ResultActions refresh(Cookie value) throws Exception {
        return http.perform(post("/api/auth/refresh").header("X-Session-Request", "1").cookie(value));
    }

    private ResultActions updateConsent(String jwt, boolean granted) throws Exception {
        return http.perform(put("/api/consents/DATA_ANALYSIS").header(HttpHeaders.AUTHORIZATION, jwt)
                .contentType(MediaType.APPLICATION_JSON).content(body(Map.of("granted", granted))));
    }

    private void assertConsentForbidden(UUID userId, Purpose purpose) {
        assertThatThrownBy(() -> consents.requireGranted(userId, purpose))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    private String body(Map<String, ?> values) throws Exception {
        return json.writeValueAsString(values);
    }

    private UUID userId(MvcResult result) throws Exception {
        return UUID.fromString(response(result).path("user").path("id").asText());
    }

    private String access(MvcResult result) throws Exception {
        return "Bearer " + response(result).path("accessToken").asText();
    }

    private JsonNode response(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private static Cookie cookie(MvcResult result) {
        String value = result.getResponse().getHeader(HttpHeaders.SET_COOKIE).split(";", 2)[0].split("=", 2)[1];
        return new Cookie("kyrsach4_refresh", value);
    }

    private static String newEmail() {
        return "test-" + UUID.randomUUID() + "@example.test";
    }
}
