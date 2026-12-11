package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** Local synthetic HTTP server tests; no PostgreSQL, real tokens or external services. */
class AnalysisClientTest {
    final ObjectMapper json=new ObjectMapper();
    final UUID job=UUID.randomUUID();
    final String token="synthetic-test-authentication-token-only";
    HttpServer server;
    AnalysisClient client;
    volatile int status=200;
    volatile String response;
    final AtomicBoolean authenticated=new AtomicBoolean();
    final AtomicBoolean redirected=new AtomicBoolean();
    final AtomicInteger requestsReceived=new AtomicInteger();
    @BeforeEach void setup() throws Exception {
        response=validResponse();
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/analyze",exchange->{
            requestsReceived.incrementAndGet();
            authenticated.set(token.equals(exchange.getRequestHeaders().getFirst("X-Analytics-Token")));
            exchange.getRequestBody().readAllBytes();
            byte[] body=response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");
            if(status==302) exchange.getResponseHeaders().set("Location","/redirected");
            exchange.sendResponseHeaders(status,body.length);
            try(var output=exchange.getResponseBody()){output.write(body);}
        });
        server.createContext("/redirected",exchange->{redirected.set(true);exchange.sendResponseHeaders(204,-1);exchange.close();});
        server.start();
        client=new AnalysisClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),token);
    }
    @AfterEach void cleanup(){server.stop(0);}
    @Test void authenticatesAndAcceptsACompleteFiniteResponse() {
        assertThat(client.compute(claim()).path("jobId").asText()).isEqualTo(job.toString());
        assertThat(authenticated.get()).isTrue();
    }
    @Test void distinguishesPermanentAndTemporaryHttpFailuresWithoutFollowingRedirects() {
        for(int code:new int[]{401,403,413,422,302}) {status=code;assertFailure(false);}
        assertThat(redirected.get()).isFalse();
        for(int code:new int[]{429,500,503}) {status=code;assertFailure(true);}
    }
    @Test void rejectsResultsForAnotherJobOrIncorrectSampleCount() throws Exception {
        var wrongJob=(ObjectNode)json.readTree(validResponse()); wrongJob.put("jobId",UUID.randomUUID().toString());
        response=json.writeValueAsString(wrongJob);assertFailure(false);
        var wrongCount=(ObjectNode)json.readTree(validResponse());((ObjectNode)wrongCount.get("sample")).put("count",2);
        response=json.writeValueAsString(wrongCount);assertFailure(false);
    }
    @Test void rejectsIncompleteNestedResponseAndWrongJsonFieldTypes() throws Exception {
        var missing=(ObjectNode)json.readTree(validResponse());
        ((ObjectNode)missing.path("overview").path("metrics").path("likes")).remove("mean");
        response=json.writeValueAsString(missing);assertFailure(false);
        var wrong=(ObjectNode)json.readTree(validResponse());wrong.put("schemaVersion",1.0);
        response=json.writeValueAsString(wrong);assertFailure(false);
    }
    @Test void rejectsOversizeResponseAsPermanentFailure() { response=" ".repeat(8*1024*1024+1);assertFailure(false); }
    @Test void acceptsLongUnicodeClusterTermsFromOtherwiseValidInput() throws Exception {
        assertAcceptedTerm("а".repeat(300));
    }
    @Test void acceptsNfkcTermsLongerThanTheOriginalSourceText() throws Exception {
        String normalized=java.text.Normalizer.normalize("\uFB03".repeat(20_000),java.text.Normalizer.Form.NFKC);
        assertThat(normalized).hasSize(60_000);
        assertAcceptedTerm(normalized);
    }
    private void assertAcceptedTerm(String term) throws Exception {
        var result=(ObjectNode)json.readTree(validResponse());
        ((ObjectNode)result.path("sample")).put("count",6).put("textCount",6);
        ((ObjectNode)result.path("activity").get(0)).put("count",6);
        var clusters=(ObjectNode)result.path("clusters");
        clusters.put("status","available").put("selectedK",2).put("silhouette",1.0);
        var items=clusters.putArray("items");
        for(int i=0;i<2;i++) {
            var item=items.addObject().put("index",i).put("size",3).putNull("averageLikes");
            item.putArray("terms").add(term);
        }
        response=json.writeValueAsString(result);
        var claim=new AnalysisData.Claim(job,UUID.randomUUID(),UUID.randomUUID(),"{}",6,false);
        assertThat(client.compute(claim).path("clusters").path("items").get(0).path("terms").get(0).asText()).isEqualTo(term);
    }
    @Test void rejectsUnconfiguredAuthenticationWithoutSendingAnyRequest() {
        var unconfigured=new AnalysisClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),"");
        assertThatThrownBy(()->unconfigured.compute(claim())).isInstanceOfSatisfying(AnalysisClient.ComputeFailure.class,
                error->assertThat(error.retryable()).isFalse());
        assertThat(authenticated.get()).isFalse();
        assertThat(requestsReceived.get()).isZero();
    }
    @Test void rejectsMalformedJsonAsPermanentFailure() { response="{broken-json";assertFailure(false); }
    @Test void rejectsDailyCounterNumbersAndInvalidDecimalStrings() throws Exception {
        for(String invalid:new String[]{"2","\"-1\"","\"1.5\"","\"not-a-number\""}) {
            var result=(ObjectNode)json.readTree(validResponse());
            ((ObjectNode)result.path("activity").get(0)).set("likes",json.readTree(invalid));
            response=json.writeValueAsString(result);assertFailure(false);
        }
    }
    private void assertFailure(boolean retryable) {
        assertThatThrownBy(()->client.compute(claim())).isInstanceOfSatisfying(AnalysisClient.ComputeFailure.class,
                error->assertThat(error.retryable()).isEqualTo(retryable));
    }
    private AnalysisData.Claim claim(){return new AnalysisData.Claim(job,UUID.randomUUID(),UUID.randomUUID(),"{}",1,false);}
    private String validResponse(){return """
            {"schemaVersion":1,"algorithmVersion":"1.0","jobId":"%s",
            "sample":{"count":1,"textCount":1,"metricsAvailable":{"likes":1,"replies":0,"reposts":1},
            "from":"2026-01-01T10:00:00Z","to":"2026-01-01T10:00:00Z","synthetic":true,"partial":false},
            "overview":{"averageTextLength":12.0,"medianTextLength":12.0,"postsPerDay":1.0,"metrics":{
            "likes":{"total":"2","available":1,"mean":2.0},"replies":{"total":"0","available":0,"mean":null},
            "reposts":{"total":"0","available":1,"mean":0.0}}},
            "activity":[{"date":"2026-01-01","count":1,"likes":"2","replies":null,"reposts":"0"}],
            "correlations":[],"clusters":{"status":"insufficient_data","silhouette":null,"selectedK":null,"items":[]},
            "warnings":["Искусственный пример для теста HTTP-клиента."]}
            """.formatted(job);}
}
