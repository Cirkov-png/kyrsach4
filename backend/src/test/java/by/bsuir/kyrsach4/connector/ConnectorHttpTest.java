package by.bsuir.kyrsach4.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ConnectorHttpTest {
    private final HttpClient client = mock(HttpClient.class);
    private final ConnectorHttp http = new ConnectorHttp(new ObjectMapper(), client, Clock.systemUTC());

    @Test
    void retriesTemporaryTransportFailureAndRechecksConsent() {
        var success = response(200, Map.of(), "{}");
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(CompletableFuture.failedFuture(new IOException("private diagnostics")))
                .thenReturn(success);
        var consentChecks = new AtomicInteger();

        assertThat(http.get("mastodon.social", "/api/v1/accounts/12", Map.of(),
                consentChecks::incrementAndGet).body().isObject()).isTrue();

        assertThat(consentChecks.get()).isEqualTo(2);
        verify(client, times(2)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void timeoutRetryStopsAfterSecondAttemptWithoutExposingDiagnostics() {
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(CompletableFuture.failedFuture(new HttpTimeoutException("private diagnostics")));

        assertThatThrownBy(() -> http.get("mastodon.social", "/api/v1/accounts/12", Map.of(), () -> {}))
                .isInstanceOfSatisfying(ConnectorException.class, error -> {
                    assertThat(error.status()).isEqualTo(504);
                    assertThat(error.getMessage()).doesNotContain("private diagnostics");
                });
        verify(client, times(2)).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void transportRetryStopsWhenConsentIsRevoked() {
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(CompletableFuture.failedFuture(new IOException("network")));
        var consentChecks = new AtomicInteger();
        var revoked = new IllegalStateException("Consent withdrawn");

        assertThatThrownBy(() -> http.get("mastodon.social", "/api/v1/accounts/12", Map.of(), () -> {
            if (consentChecks.incrementAndGet() > 1) throw revoked;
        })).isSameAs(revoked);
        verify(client).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void invalidPayloadIsNotRetried() {
        var invalid = response(200, Map.of(), "not json");
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(invalid);
        assertThatThrownBy(() -> http.get("mastodon.social", "/api/v1/accounts/12", Map.of(), () -> {}))
                .isInstanceOf(ConnectorException.class);
        verify(client).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void oversizedBodyFailureIsNotRetried() {
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("size limit")));
        assertThatThrownBy(() -> http.get("mastodon.social", "/api/v1/accounts/12", Map.of(), () -> {}))
                .isInstanceOf(ConnectorException.class);
        verify(client).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void tlsVerificationFailureIsNotRetried() {
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(CompletableFuture.failedFuture(new javax.net.ssl.SSLHandshakeException("private certificate diagnostics")));
        assertThatThrownBy(() -> http.get("mastodon.social", "/api/v1/accounts/12", Map.of(), () -> {}))
                .isInstanceOfSatisfying(ConnectorException.class,
                        error -> assertThat(error.getMessage()).doesNotContain("private certificate diagnostics"));
        verify(client).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void checksConsentOnRetryAndUsesEncodedQueryOnFixedHttpsHost() {
        var limited = response(429, Map.of("Retry-After", List.of("0")), "{}");
        var success = response(200, Map.of(), "{\"feed\":[]}");
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(limited)
                .thenReturn(success);
        var consentChecks = new AtomicInteger();

        assertThat(http.get("public.api.bsky.app", "/xrpc/app.bsky.feed.getAuthorFeed",
                Map.of("cursor", "space +%&"), consentChecks::incrementAndGet).body().path("feed").isArray()).isTrue();

        assertThat(consentChecks.get()).isEqualTo(2);
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(2)).sendAsync(request.capture(), any());
        assertThat(request.getValue().uri().toString()).isEqualTo(
                "https://public.api.bsky.app/xrpc/app.bsky.feed.getAuthorFeed?cursor=space+%2B%25%26");
    }

    @Test
    void stopsAfterConsentWasRevoked() {
        var unavailable = response(503, Map.of("Retry-After", List.of("0")), "{}");
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(unavailable);
        var consentChecks = new AtomicInteger();
        var revoked = new IllegalStateException("Consent withdrawn");

        assertThatThrownBy(() -> http.get("mastodon.social", "/api/v1/accounts/12", Map.of(), () -> {
            if (consentChecks.incrementAndGet() > 1) {
                throw revoked;
            }
        })).isSameAs(revoked);
        verify(client).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void returnsRateLimitWithoutRetryWhenBackoffIsTooLong() {
        var limited = response(429, Map.of("Retry-After", List.of("20")), "upstream diagnostics");
        when(client.<byte[]>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(limited);

        assertThatThrownBy(() -> http.get("mastodon.social", "/api/v1/accounts/12", Map.of(), () -> {}))
                .isInstanceOfSatisfying(ConnectorException.class, error -> {
                    assertThat(error.status()).isEqualTo(429);
                    assertThat(error.getMessage()).doesNotContain("upstream diagnostics");
                });
        verify(client).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void responseSubscriberCancelsWhenSizeLimitIsExceeded() {
        var body = ConnectorHttp.boundedBody();
        var subscription = mock(Flow.Subscription.class);
        body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.allocate(ConnectorHttp.MAX_RESPONSE_BYTES + 1)));

        assertThatThrownBy(() -> body.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS))
                .hasCauseInstanceOf(IllegalStateException.class);
        verify(subscription).cancel();
    }

    @Test
    void responseSubscriberAccumulatesChunksInOrder() throws Exception {
        var body = ConnectorHttp.boundedBody();
        var subscription = mock(Flow.Subscription.class);
        body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{1, 2}), ByteBuffer.wrap(new byte[]{3})));
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{4})));
        body.onComplete();

        assertThat(body.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS))
                .containsExactly(new byte[]{1, 2, 3, 4});
        verify(subscription, times(3)).request(1);
    }

    private static CompletableFuture<HttpResponse<byte[]>> response(int status, Map<String, List<String>> headers,
                                                                    String content) {
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.headers()).thenReturn(HttpHeaders.of(headers, (name, value) -> true));
        when(response.body()).thenReturn(content.getBytes(StandardCharsets.UTF_8));
        return CompletableFuture.completedFuture(response);
    }
}
