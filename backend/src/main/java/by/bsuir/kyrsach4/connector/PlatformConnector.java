package by.bsuir.kyrsach4.connector;

import java.time.Instant;
import java.util.List;

public interface PlatformConnector {
    String platform();

    String authority();

    Feed fetch(String profileReference, Runnable checkConsent);

    record Feed(String profileExternalId, String displayName, String handle, List<Post> posts, boolean partial) {}

    record Post(String externalId, Instant publishedAt, String text, String language, List<String> hashtags,
                Instant metricsObservedAt, Long likes, Long replies, Long reposts) {}
}
