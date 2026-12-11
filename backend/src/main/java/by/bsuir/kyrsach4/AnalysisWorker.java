package by.bsuir.kyrsach4;

import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableKafka
@EnableScheduling
@ConditionalOnProperty(name = "app.analysis.enabled", havingValue = "true", matchIfMissing = true)
class AnalysisQueueConfiguration {
    @Bean
    NewTopic analysisTopic(
            @Value("${app.analysis.topic:kyrsach4.analysis.requested}") String topic) {
        return TopicBuilder.name(topic).partitions(1).replicas(1).build();
    }
}

@Component
@ConditionalOnProperty(name = "app.analysis.enabled", havingValue = "true", matchIfMissing = true)
class AnalysisWorker {
    private static final Logger log = LoggerFactory.getLogger(AnalysisWorker.class);
    private final AnalysisService service;
    private final AnalysisRepository jobs;
    private final AnalysisClient client;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    AnalysisWorker(
            AnalysisService service,
            AnalysisRepository jobs,
            AnalysisClient client,
            KafkaTemplate<String, String> kafka,
            @Value("${app.analysis.topic:kyrsach4.analysis.requested}") String topic) {
        this.service = service;
        this.jobs = jobs;
        this.client = client;
        this.kafka = kafka;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${app.analysis.publish-delay-ms:1000}")
    public void publish() {
        for (var event : jobs.pendingEvents()) {
            try {
                kafka.send(topic, event.job().toString(), event.job().toString())
                        .get(8, TimeUnit.SECONDS);
                jobs.markPublished(event);
                log.info("event=analysis_published job={} generation={}", event.job(), event.generation());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                long delay = Math.min(60, 1L << Math.min(6, event.attempts()));
                jobs.deferPublication(event, delay);
                log.warn("Analysis event publication deferred job={}", event.job());
            }
        }
    }

    @KafkaListener(
            topics = "${app.analysis.topic:kyrsach4.analysis.requested}",
            groupId = "${spring.kafka.consumer.group-id:kyrsach4-analysis}")
    public void receive(String message) {
        UUID id;
        try {
            id = UUID.fromString(message);
        } catch (IllegalArgumentException ex) {
            log.warn("Ignored malformed analysis event");
            return;
        }
        var claim = service.claim(id);
        if (claim == null) return;
        try {
            service.complete(claim, client.compute(claim));
            log.info("Analysis computation processed job={}", id);
        } catch (AnalysisClient.ComputeFailure ex) {
            service.failed(claim, ex.retryable());
            log.warn("Analysis computation deferred or failed job={}", id);
        } catch (RuntimeException ex) {
            service.failed(claim, true);
            log.error(
                    "Analysis processing failed job={} type={}", id, ex.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelayString = "${app.analysis.recover-delay-ms:5000}")
    public void recover() {
        for (UUID id : jobs.expiredJobs()) service.recover(id);
    }
}
