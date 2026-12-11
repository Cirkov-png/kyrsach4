package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real PostgreSQL + Kafka + authenticated Python. Never runs as an ordinary unit test. */
@SpringBootTest(properties={"app.analysis.enabled=true","app.analysis.topic=kyrsach4.analysis.pipeline.it",
        "spring.kafka.consumer.group-id=kyrsach4-pipeline-it","app.analytics.url=${ANALYTICS_URL:http://127.0.0.1:18000}",
        "app.analytics.token=${ANALYTICS_TOKEN}",
        "spring.datasource.url=${PIPELINE_DB_URL:jdbc:postgresql://127.0.0.1:15432/kyrsach4_pipeline_it}"})
@ActiveProfiles("local")
@AutoConfigureMockMvc
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named="KYRSACH_PIPELINE_TESTS",matches="true")
class PipelineFlowTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired KafkaTemplate<String,String> kafka;
    @MockitoSpyBean AnalysisClient client;
    @Value("${spring.kafka.bootstrap-servers}") String brokers;
    private static final String TOPIC="kyrsach4.analysis.pipeline.it";
    private static final String GROUP="kyrsach4-pipeline-it";
    AnalysisTestSupport fixture;
    @BeforeEach void setup() { fixture=new AnalysisTestSupport(http,json,db); }
    @AfterEach void cleanup() { fixture.clean(); }

    @Test void realOutboxKafkaPythonPersistsOneResultAndDuplicateDeliveryDoesNotRecompute() throws Exception {
        var owner=fixture.register(); UUID id=fixture.job(owner,fixture.source(owner));
        await().atMost(Duration.ofSeconds(90)).untilAsserted(()->assertThat(fixture.jobStatus(id)).isEqualTo("COMPLETED"));
        assertThat(fixture.results(id)).isEqualTo(1);
        http.perform(get("/api/analyses/"+id).header(HttpHeaders.AUTHORIZATION,owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.jobId").value(id.toString()))
                .andExpect(jsonPath("$.result.sample.count").value(8)).andExpect(jsonPath("$.result.sample.synthetic").value(true));
        int attempts=db.queryForObject("SELECT attempts FROM analysis_jobs WHERE id=?",Integer.class,id);
        var first=kafka.send(TOPIC,id.toString(),id.toString()).get(10,TimeUnit.SECONDS).getRecordMetadata();
        var second=kafka.send(TOPIC,id.toString(),id.toString()).get(10,TimeUnit.SECONDS).getRecordMetadata();
        try(var admin=AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,brokers))) {
            await().atMost(Duration.ofSeconds(30)).untilAsserted(()-> {
                var offsets=admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata().get(5,TimeUnit.SECONDS);
                assertThat(offsets.get(new TopicPartition(first.topic(),first.partition()))).isNotNull();
                assertThat(offsets.get(new TopicPartition(second.topic(),second.partition())).offset()).isGreaterThan(second.offset());
            });
        }
        assertThat(fixture.results(id)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT attempts FROM analysis_jobs WHERE id=?",Integer.class,id)).isEqualTo(attempts);
    }

    @Test void transientComputeFailureIsRetriedThroughOutboxThenCallsRealPython() throws Exception {
        var owner=fixture.register(); UUID source=fixture.source(owner);
        AtomicInteger calls=new AtomicInteger();
        // This context owns only these disposable users; other IDs always call the genuine client.
        doAnswer(invocation->{
            AnalysisData.Claim claim=invocation.getArgument(0);
            if(claim.user().equals(owner.user()) && calls.getAndIncrement()==0) throw new AnalysisClient.ComputeFailure(true);
            return invocation.callRealMethod();
        }).when(client).compute(any());
        UUID id=fixture.job(owner,source);
        await().atMost(Duration.ofSeconds(90)).untilAsserted(()->assertThat(fixture.jobStatus(id)).isEqualTo("COMPLETED"));
        assertThat(calls.get()).isEqualTo(2); assertThat(fixture.results(id)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT attempts FROM analysis_jobs WHERE id=?",Integer.class,id)).isEqualTo(2);
    }
}

