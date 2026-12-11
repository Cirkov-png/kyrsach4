package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

@Component
class AnalysisClient {
    private static final Logger log = LoggerFactory.getLogger(AnalysisClient.class);
    static final class ComputeFailure extends RuntimeException {
        private final boolean retryable;

        ComputeFailure(boolean retryable) {
            super("Analysis computation unavailable");
            this.retryable = retryable;
        }

        boolean retryable() {
            return retryable;
        }
    }

    private final ObjectMapper json;
    private final URI endpoint;
    private final String token;
    private final HttpClient http =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

    AnalysisClient(
            ObjectMapper json,
            @Value("${app.analytics.url:http://127.0.0.1:18000}") String url,
            @Value("${app.analytics.token:}") String token) {
        this.json = json;
        this.endpoint = URI.create(url + "/analyze");
        this.token = token;
        if (!List.of("http", "https").contains(endpoint.getScheme())
                || endpoint.getHost() == null
                || endpoint.getUserInfo() != null)
            throw new IllegalStateException("Invalid configured analytics endpoint");
    }

    public JsonNode compute(AnalysisData.Claim claim) {
        long started = System.nanoTime();
        log.info("event=compute_requested job={} posts={}", claim.id(), claim.sampleCount());
        if (token.length() < 32) throw new ComputeFailure(false);
        var request =
                HttpRequest.newBuilder(endpoint)
                        .timeout(Duration.ofSeconds(40))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json")
                        .header("X-Analytics-Token", token)
                        .POST(HttpRequest.BodyPublishers.ofString(claim.input()))
                        .build();
        var pending = http.sendAsync(request, ignored -> new LimitedBody());
        try {
            HttpResponse<byte[]> response = pending.get(45, TimeUnit.SECONDS);
            if (response.statusCode() != 200)
                throw new ComputeFailure(
                        response.statusCode() == 429 || response.statusCode() >= 500);
            JsonNode result;
            try {
                result = json.readTree(response.body());
            } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
                throw new ComputeFailure(false);
            }
            if (result == null || !AnalysisResultValidator.valid(result, claim))
                throw new ComputeFailure(false);
            log.info("event=compute_received job={} durationMs={}", claim.id(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return result;
        } catch (ComputeFailure ex) {
            throw ex;
        } catch (java.util.concurrent.ExecutionException ex) {
            pending.cancel(true);
            if (ex.getCause() instanceof ComputeFailure failure) throw failure;
            throw new ComputeFailure(true);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            pending.cancel(true);
            throw new ComputeFailure(true);
        } catch (Exception ex) {
            pending.cancel(true);
            throw new ComputeFailure(true);
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private static final int LIMIT = 8 * 1024 * 1024;
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        public CompletionStage<byte[]> getBody() {
            return result;
        }

        public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            value.request(1);
        }

        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > LIMIT - bytes.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new ComputeFailure(false));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        public void onComplete() {
            result.complete(bytes.toByteArray());
        }
    }
}
