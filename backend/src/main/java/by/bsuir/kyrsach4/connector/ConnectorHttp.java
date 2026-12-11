package by.bsuir.kyrsach4.connector;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import javax.net.ssl.SSLException;

@Component
final class ConnectorHttp {
    private static final Logger log = LoggerFactory.getLogger(ConnectorHttp.class);
    private static final Set<String> AUTHORITIES = Set.of("public.api.bsky.app", "mastodon.social");
    private static final Set<Integer> RETRYABLE_STATUSES = Set.of(429, 500, 502, 503, 504);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_BACKOFF = Duration.ofMillis(250);
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(1);
    static final int MAX_RESPONSE_BYTES = 1024 * 1024;
    private final ObjectReader reader;
    private final HttpClient client;
    private final Clock clock;

    @Autowired
    ConnectorHttp(ObjectMapper mapper) {
        this(mapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build(), Clock.systemUTC());
    }

    ConnectorHttp(ObjectMapper mapper, HttpClient client, Clock clock) {
        this.reader = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.client = client;
        this.clock = clock;
    }

    Response get(String authority, String path, Map<String, String> parameters, Runnable checkConsent) {
        if (!AUTHORITIES.contains(authority) || !path.matches("/[a-zA-Z0-9._/-]+")) {
            throw new IllegalArgumentException("Invalid fixed provider endpoint");
        }
        String query = parameters.entrySet().stream()
                .map(parameter -> encode(parameter.getKey()) + "=" + encode(parameter.getValue()))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "https://" + authority + path + (query.isEmpty() ? "" : "?" + query)))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .header("User-Agent", "kyrsach4-coursework/1")
                .GET()
                .build();

        for (int attempt = 0; ; attempt++) {
            checkConsent.run();
            long started = System.nanoTime();
            HttpResponse<byte[]> response;
            try {
                response = send(request);
            } catch (TransportFailure failure) {
                log.warn("event=provider_request provider={} attempt={} outcome={} durationMs={}",
                        authority, attempt + 1, failure.timedOut ? "timeout" : "transport_error", elapsed(started));
                if (attempt == 0) {
                    pause(DEFAULT_BACKOFF);
                    continue;
                }
                throw failure.timedOut ? timeout() : new ConnectorException(502,
                        "Не удалось получить ответ внешней платформы.");
            } catch (ConnectorException failure) {
                log.warn("event=provider_request provider={} attempt={} outcome=rejected status={} durationMs={}",
                        authority, attempt + 1, failure.status(), elapsed(started));
                throw failure;
            }
            int status = response.statusCode();
            log.info("event=provider_response provider={} attempt={} status={} durationMs={}",
                    authority, attempt + 1, status, elapsed(started));
            if (status == 200) {
                try {
                    JsonNode body = reader.readTree(response.body());
                    if (body != null && (body.isArray() || body.isObject())) {
                        return new Response(body, response.headers(), clock.instant());
                    }
                } catch (IOException ignored) {
                    // Report the error without putting the upstream body in a message.
                }
                throw invalidResponse();
            }
            if (attempt == 0 && RETRYABLE_STATUSES.contains(status)) {
                Duration backoff = retryDelay(response.headers(), status);
                if (backoff.compareTo(MAX_BACKOFF) <= 0) {
                    log.info("event=provider_retry provider={} attempt={} delayMs={}", authority, attempt + 1, backoff.toMillis());
                    pause(backoff);
                    continue;
                }
            }
            throw providerError(status);
        }
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        var pending = client.sendAsync(request, ignored -> boundedBody());
        try {
            return pending.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            pending.cancel(true);
            throw new TransportFailure(true);
        } catch (InterruptedException interrupted) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw interruptedRequest();
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof HttpTimeoutException) {
                throw new TransportFailure(true);
            }
            if (failed.getCause() instanceof IOException && !(failed.getCause() instanceof SSLException)) {
                throw new TransportFailure(false);
            }
            throw new ConnectorException(502, "Не удалось получить ответ внешней платформы.");
        }
    }

    private static void pause(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interruptedRequest();
        }
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static final class TransportFailure extends RuntimeException {
        private final boolean timedOut;

        private TransportFailure(boolean timedOut) {
            super("Temporary provider transport failure");
            this.timedOut = timedOut;
        }
    }

    static HttpResponse.BodySubscriber<byte[]> boundedBody() {
        return new HttpResponse.BodySubscriber<>() {
            private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            private final CompletableFuture<byte[]> body = new CompletableFuture<>();
            private Flow.Subscription subscription;

            @Override
            public CompletionStage<byte[]> getBody() {
                return body;
            }

            @Override
            public void onSubscribe(Flow.Subscription upstream) {
                subscription = upstream;
                upstream.request(1);
            }

            @Override
            public void onNext(List<ByteBuffer> buffers) {
                for (ByteBuffer buffer : buffers) {
                    if (buffer.remaining() > MAX_RESPONSE_BYTES - bytes.size()) {
                        subscription.cancel();
                        body.completeExceptionally(new IllegalStateException("Provider response exceeds the size limit"));
                        return;
                    }
                    byte[] part = new byte[buffer.remaining()];
                    buffer.get(part);
                    bytes.writeBytes(part);
                }
                subscription.request(1);
            }

            @Override
            public void onError(Throwable error) {
                body.completeExceptionally(error);
            }

            @Override
            public void onComplete() {
                body.complete(bytes.toByteArray());
            }
        };
    }

    private Duration retryDelay(HttpHeaders headers, int status) {
        String retryAfter = headers.firstValue("Retry-After").orElse("").strip();
        if (!retryAfter.isEmpty()) {
            try {
                return Duration.ofSeconds(Math.max(0, Long.parseLong(retryAfter)));
            } catch (NumberFormatException ignored) {
                try {
                    return until(ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
                } catch (DateTimeParseException invalid) {
                    // Fall back to the provider-specific reset or the short default delay.
                }
            }
        }
        if (status == 429) {
            try {
                return until(Instant.parse(headers.firstValue("X-RateLimit-Reset").orElse("")));
            } catch (DateTimeParseException ignored) {
                return DEFAULT_BACKOFF;
            }
        }
        return DEFAULT_BACKOFF;
    }

    private Duration until(Instant retryAt) {
        Duration duration = Duration.between(clock.instant(), retryAt);
        return duration.isNegative() ? Duration.ZERO : duration;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static ConnectorException providerError(int status) {
        return switch (status) {
            case 400 -> new ConnectorException(400, "Внешняя платформа отклонила идентификатор профиля или запрос.");
            case 404, 410 -> new ConnectorException(404, "Публичный профиль на внешней платформе не найден.");
            case 429 -> new ConnectorException(429, "Внешняя платформа ограничила число запросов. Повторите позже.");
            case 500, 502, 503, 504 -> new ConnectorException(503, "Внешняя платформа временно недоступна.");
            default -> new ConnectorException(502, "Внешняя платформа вернула неожиданный ответ.");
        };
    }

    static ConnectorException invalidResponse() {
        return new ConnectorException(502, "Внешняя платформа вернула некорректный ответ.");
    }

    private static ConnectorException timeout() {
        return new ConnectorException(504, "Внешняя платформа не ответила вовремя.");
    }

    private static ConnectorException interruptedRequest() {
        return new ConnectorException(503, "Запрос к внешней платформе был прерван.");
    }

    record Response(JsonNode body, HttpHeaders headers, Instant observedAt) {}
}
