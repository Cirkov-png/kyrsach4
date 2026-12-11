package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real owner-bound fixture setup shared by state and live-pipeline verification. */
final class AnalysisTestSupport {
    record Session(UUID user, String bearer, String password) {}
    private final MockMvc http;
    private final ObjectMapper json;
    private final JdbcTemplate db;
    private final List<UUID> users = new ArrayList<>();
    AnalysisTestSupport(MockMvc http, ObjectMapper json, JdbcTemplate db) { this.http=http; this.json=json; this.db=db; }
    Session register() throws Exception {
        String password=UUID.randomUUID().toString();
        var response=http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                "email","analysis-state-"+UUID.randomUUID()+"@example.test","password",password,"displayName","Искусственный пример"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        JsonNode value=json.readTree(response.getContentAsByteArray());
        UUID user=UUID.fromString(value.path("user").path("id").asText()); users.add(user);
        return new Session(user,"Bearer "+value.path("accessToken").asText(),password);
    }
    void consent(Session user, boolean granted) throws Exception {
        http.perform(put("/api/consents/DATA_ANALYSIS").header(HttpHeaders.AUTHORIZATION,user.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("granted",granted))))
                .andExpect(status().isOk());
    }
    UUID source(Session user) throws Exception {
        consent(user,true);
        var archive=json.createObjectNode().put("schemaVersion",1).put("datasetKind","synthetic");
        archive.putObject("origin").put("platform","archive").put("authority","local").put("profileExternalId","synthetic-"+UUID.randomUUID());
        var posts=archive.putArray("posts");
        for(int i=0;i<8;i++) {
            var post=posts.addObject().put("externalId","synthetic-"+i)
                    .put("publishedAt",Instant.parse("2026-01-01T10:00:00Z").plusSeconds(i*86400L).toString())
                    .put("text",i%2==0?"Природа лес поход река "+"лес ".repeat(i+1):"Учёба программа Java algorithm "+"код ".repeat(i+1))
                    .putNull("language").put("metricsObservedAt","2026-03-01T00:00:00Z");
            post.putArray("hashtags").add(i%2==0?"природа":"учёба");
            post.putObject("metrics").put("likes",i).putNull("replies").put("reposts",0);
        }
        var response=http.perform(post("/api/sources/import").header(HttpHeaders.AUTHORIZATION,user.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(archive)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsByteArray()).path("source").path("id").asText());
    }
    UUID job(Session user, UUID source) throws Exception {
        var response=http.perform(post("/api/analyses").header(HttpHeaders.AUTHORIZATION,user.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("sourceId",source,"maxClusters",3))))
                .andExpect(status().isAccepted()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsByteArray()).path("id").asText());
    }
    String jobStatus(UUID job) { return db.queryForObject("SELECT status FROM analysis_jobs WHERE id=?",String.class,job); }
    int results(UUID job) { return db.queryForObject("SELECT count(*) FROM analysis_results WHERE job_id=?",Integer.class,job); }
    void clean() { for(UUID user:users) db.update("DELETE FROM users WHERE id=?",user); }
}

