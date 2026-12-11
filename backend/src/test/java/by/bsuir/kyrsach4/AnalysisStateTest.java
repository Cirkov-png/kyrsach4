package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Holds genuine database claims across conflicting public operations; no timing races. */
@SpringBootTest(properties="app.analysis.enabled=false")
@ActiveProfiles("local")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="KYRSACH_INTEGRATION_TESTS",matches="true")
class AnalysisStateTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AnalysisService service;
    AnalysisTestSupport fixture;
    @BeforeEach void setup() { fixture=new AnalysisTestSupport(http,json,db); }
    @AfterEach void cleanup() { fixture.clean(); }

    @Test void cancelledRunningClaimCannotCommitAndDuplicateClaimIsNoOp() throws Exception {
        var owner=fixture.register(); UUID id=fixture.job(owner,fixture.source(owner));
        var claim=service.claim(id);
        assertThat(claim).isNotNull(); assertThat(service.claim(id)).isNull();
        http.perform(post("/api/analyses/"+id+"/cancel").header(HttpHeaders.AUTHORIZATION,owner.bearer())).andExpect(status().isOk());
        service.complete(claim,json.createObjectNode().put("jobId",id.toString()));
        service.failed(claim,true);
        assertThat(fixture.jobStatus(id)).isEqualTo("CANCELLED"); assertThat(fixture.results(id)).isZero();
    }
    @Test void revocationThenRegrantCannotAuthorizeAnAlreadyRunningSnapshot() throws Exception {
        var owner=fixture.register(); UUID id=fixture.job(owner,fixture.source(owner));
        var claim=service.claim(id); assertThat(claim).isNotNull();
        fixture.consent(owner,false); fixture.consent(owner,true);
        service.complete(claim,json.createObjectNode().put("jobId",id.toString()));
        assertThat(fixture.jobStatus(id)).isEqualTo("CANCELLED"); assertThat(fixture.results(id)).isZero();
    }
    @Test void expiredLeaseRecoveryRejectsOldAttemptAndCommitsOnlyNewAttemptOnce() throws Exception {
        var owner=fixture.register(); UUID id=fixture.job(owner,fixture.source(owner));
        var stale=service.claim(id); assertThat(stale).isNotNull();
        db.update("UPDATE analysis_jobs SET lease_until=now()-interval '1 second' WHERE id=?",id);
        service.recover(id);
        assertThat(fixture.jobStatus(id)).isEqualTo("QUEUED");
        db.update("UPDATE analysis_jobs SET next_attempt_at=now() WHERE id=?",id);
        var fresh=service.claim(id); assertThat(fresh).isNotNull(); assertThat(fresh.lease()).isNotEqualTo(stale.lease());
        service.complete(stale,json.createObjectNode().put("attempt","stale"));
        service.failed(stale,true);
        assertThat(fixture.jobStatus(id)).isEqualTo("RUNNING"); assertThat(fixture.results(id)).isZero();
        service.complete(fresh,json.createObjectNode().put("attempt","fresh"));
        service.complete(fresh,json.createObjectNode().put("attempt","duplicate"));
        assertThat(fixture.jobStatus(id)).isEqualTo("COMPLETED"); assertThat(fixture.results(id)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT payload->>'attempt' FROM analysis_results WHERE job_id=?",String.class,id)).isEqualTo("fresh");
    }
    @Test void transientFailuresStopAfterThreeClaimsAndPermanentFailureDoesNotRetry() throws Exception {
        var owner=fixture.register(); UUID source=fixture.source(owner); UUID id=fixture.job(owner,source);
        for(int attempt=1;attempt<=3;attempt++) {
            var claim=service.claim(id); assertThat(claim).isNotNull(); service.failed(claim,true);
            assertThat(fixture.jobStatus(id)).isEqualTo(attempt==3?"FAILED":"QUEUED");
            assertThat(db.queryForObject("SELECT attempts FROM analysis_jobs WHERE id=?",Integer.class,id)).isEqualTo(attempt);
            db.update("UPDATE analysis_jobs SET next_attempt_at=now() WHERE id=?",id);
        }
        assertThat(service.claim(id)).isNull(); assertThat(fixture.results(id)).isZero();
        UUID permanent=fixture.job(owner,source); service.failed(service.claim(permanent),false);
        assertThat(fixture.jobStatus(permanent)).isEqualTo("FAILED");
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE job_id=?",Integer.class,permanent)).isZero();
    }
    @Test void deletingSourceDuringComputeDoesNotResurrectJobsOrResults() throws Exception {
        var owner=fixture.register(); UUID source=fixture.source(owner); UUID id=fixture.job(owner,source);
        var claim=service.claim(id); assertThat(claim).isNotNull();
        http.perform(delete("/api/sources/"+source).header(HttpHeaders.AUTHORIZATION,owner.bearer())).andExpect(status().isNoContent());
        service.complete(claim,json.createObjectNode()); service.failed(claim,true);
        assertThat(fixture.results(id)).isZero(); assertThat(service.claim(id)).isNull();
    }
    @Test void deletingUserDuringComputeDoesNotResurrectJobsOrResults() throws Exception {
        var owner=fixture.register(); UUID id=fixture.job(owner,fixture.source(owner));
        var claim=service.claim(id); assertThat(claim).isNotNull();
        http.perform(delete("/api/me").header(HttpHeaders.AUTHORIZATION,owner.bearer()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("password",owner.password())))).andExpect(status().isNoContent());
        service.complete(claim,json.createObjectNode()); service.failed(claim,true);
        assertThat(fixture.results(id)).isZero(); assertThat(service.claim(id)).isNull();
    }
}

