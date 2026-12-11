package by.bsuir.kyrsach4.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "KYRSACH_CONNECTOR_LIVE", matches = "true")
class OfficialProviderProbeTest {
    private final ConnectorHttp http = new ConnectorHttp(new ObjectMapper());

    @Test
    void readsOfficialBlueskyProfileAndPosts() {
        assertPublicFeed(new BlueskyConnector(http), "bsky.app");
    }

    @Test
    void readsOfficialMastodonProfileAndPosts() {
        assertPublicFeed(new MastodonConnector(http), "@Mastodon@mastodon.social");
    }

    private static void assertPublicFeed(PlatformConnector connector, String publicProfile) {
        var consentChecks = new AtomicInteger();
        PlatformConnector.Feed feed = connector.fetch(publicProfile, consentChecks::incrementAndGet);
        assertThat(feed.profileExternalId()).isNotBlank();
        boolean hasUsablePost = feed.posts().stream().anyMatch(post -> !post.text().isBlank()
                && post.publishedAt().isBefore(post.metricsObservedAt()) && post.likes() != null
                && post.replies() != null && post.reposts() != null);
        assertThat(hasUsablePost).as("The official account exposes at least one usable public post").isTrue();
        assertThat(consentChecks.get()).isBetween(2, 8);
    }
}
