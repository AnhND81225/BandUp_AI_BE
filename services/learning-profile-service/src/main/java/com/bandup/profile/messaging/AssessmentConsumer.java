package com.bandup.profile.messaging;

import com.bandup.profile.client.ServiceHttp;
import com.bandup.profile.exception.ProfileProblem;
import com.bandup.profile.learning.ProfileProjection;
import com.bandup.profile.persistence.AdaptiveStore;
import com.bandup.profile.privacy.PrivacyGuard;
import java.time.*;
import java.util.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AssessmentConsumer implements AutoCloseable {
  private final AdaptiveStore s;
  private final ProfileProjection projection;
  private final ServiceHttp http;
  private final String assessment, practice;
  private final Consumer<String, String> consumer;
  private final boolean enabled;
  private final io.micrometer.core.instrument.binder.kafka.KafkaClientMetrics metrics;
  private Instant nextPoll = Instant.EPOCH;
  private int failures;

  AssessmentConsumer(
      AdaptiveStore s,
      ProfileProjection projection,
      ServiceHttp http,
      @Value("${ASSESSMENT_URL:http://assessment-service:8084}") String assessment,
      @Value("${PRACTICE_URL:http://practice-service:8083}") String practice,
      @Value("${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}") String brokers,
      @Value("${bandup.consumer.enabled:true}") boolean enabled,
      @Value("${KAFKA_SECURITY_PROTOCOL:PLAINTEXT}") String protocol,
      @Value("${KAFKA_SASL_MECHANISM:SCRAM-SHA-512}") String mechanism,
      @Value("${KAFKA_SASL_JAAS_CONFIG:}") String jaas,
      io.micrometer.core.instrument.MeterRegistry registry) {
    this.s = s;
    this.projection = projection;
    this.http = http;
    this.assessment = assessment;
    this.practice = practice;
    this.enabled = enabled;
    var p = new Properties();
    p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, brokers);
    p.put(ConsumerConfig.GROUP_ID_CONFIG, "bandup-profile-v1");
    p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
    p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    p.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 10);
    p.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, 300000);
    p.put(ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 3000);
    p.put("security.protocol", protocol);
    p.put("ssl.endpoint.identification.algorithm", "https");
    if (protocol.startsWith("SASL")) {
      p.put("sasl.mechanism", mechanism);
      p.put("sasl.jaas.config", jaas);
    }
    consumer = new KafkaConsumer<>(p);
    metrics = new io.micrometer.core.instrument.binder.kafka.KafkaClientMetrics(consumer);
    metrics.bindTo(registry);
    consumer.subscribe(List.of("bandup.assessment.events.v1", "bandup.practice.corrections.v1"));
  }

  @Scheduled(fixedDelayString = "${bandup.consumer.delay-ms:1000}")
  void tick() {
    if (enabled) poll();
  }

  public synchronized void poll() {
    if (Instant.now().isBefore(nextPoll)) return;
    try {
      for (var record : consumer.poll(Duration.ofMillis(100))) {
        accept(record.value(), record.key());
        consumer.commitSync(
            Map.of(
                new org.apache.kafka.common.TopicPartition(record.topic(), record.partition()),
                new OffsetAndMetadata(record.offset() + 1)),
            Duration.ofSeconds(3));
      }
      failures = 0;
      nextPoll = Instant.EPOCH;
    } catch (RuntimeException ex) {
      try {
        var offsets = consumer.committed(consumer.assignment(), Duration.ofSeconds(3));
        for (var partition : consumer.assignment()) {
          var offset = offsets.get(partition);
          if (offset == null) consumer.seekToBeginning(List.of(partition));
          else consumer.seek(partition, offset.offset());
        }
      } catch (org.apache.kafka.common.KafkaException ignored) {
      }
      nextPoll = Instant.now().plusSeconds(Math.min(60, 1L << Math.min(failures++, 6)));
      org.slf4j.LoggerFactory.getLogger(AssessmentConsumer.class)
          .warn("Profile projection pending: type={}", ex.getClass().getSimpleName());
    }
  }

  public boolean accept(String body, String key) {
    Map<String, Object> event;
    String type;
    UUID id;
    try {
      if (body == null || body.length() > 16000) throw new IllegalArgumentException();
      event = s.parse(body);
      type = Objects.toString(event.get("type"), "");
      // This private topic also carries M4 submissions, already consumed by Assessment.
      if (type.equals("attempt.submitted")) return false;
      validate(event, key);
      id = UUID.fromString(event.get("eventId").toString());
    } catch (RuntimeException ex) {
      reject(body, "EVENT_SCHEMA_INVALID");
      return false;
    }
    if (PrivacyGuard.erased(s.db, event.get("ownerId").toString())) return false;
    if (projection.applied(id)) return false;
    try {
      String owner = event.get("ownerId").toString();
      if (type.equals("correction.completed")) {
        var payload = s.json.valueToTree(event.get("payload"));
        var check =
            http.get(
                practice
                    + "/internal/practice/corrections/"
                    + payload.path("checkId").asString()
                    + "?ownerId="
                    + ServiceHttp.encode(owner));
        return projection.correction(event, check);
      }
      var result =
          http.get(
              assessment
                  + "/internal/assessments/"
                  + event.get("aggregateId")
                  + "/projection?ownerId="
                  + ServiceHttp.encode(owner));
      return projection.assessment(event, result);
    } catch (ProfileProblem ex) {
      if (ex.getStatusCode().value() == 404
          || ex.code.equals("RAG_CITATION_INVALID")
          || ex.code.equals("CONTENT_NOT_AVAILABLE")) {
        reject(body, "SOURCE_OR_EVIDENCE_REVIEW_REQUIRED");
        s.tx.executeWithoutResult(tx -> {
          String owner = event.get("ownerId").toString();
          s.lock(owner);
          s.db
              .sql(
                  "INSERT INTO projection_checkpoint(owner_id,revision,last_event_id,last_error) VALUES(:owner,0,:event,'SOURCE_OR_EVIDENCE_REVIEW_REQUIRED') ON CONFLICT(owner_id) DO UPDATE SET last_event_id=:event,last_error='SOURCE_OR_EVIDENCE_REVIEW_REQUIRED'")
              .param("owner", owner)
              .param("event", id)
              .update();
        });
        return false;
      }
      throw ex;
    } catch (IllegalArgumentException ex) {
      reject(body, "PROJECTION_RELATIONSHIP_INVALID");
      return false;
    }
  }

  static void validate(Map<String, Object> e, String key) {
    if (!e.keySet()
            .equals(
                Set.of(
                    "eventId",
                    "type",
                    "schemaVersion",
                    "occurredAt",
                    "ownerId",
                    "aggregateId",
                    "aggregateRevision",
                    "correlationId",
                    "payload"))
        || !Integer.valueOf(1).equals(e.get("schemaVersion"))) throw new IllegalArgumentException();
    UUID.fromString(e.get("eventId").toString());
    UUID.fromString(e.get("aggregateId").toString());
    UUID.fromString(e.get("correlationId").toString());
    Instant.parse(e.get("occurredAt").toString());
    String owner = e.get("ownerId").toString();
    if (owner.isBlank()
        || owner.length() > 255
        || !owner.equals(key)
        || !(e.get("aggregateRevision") instanceof Number n)
        || n.doubleValue() != n.longValue()
        || n.longValue() < 1) throw new IllegalArgumentException();
    var p = new tools.jackson.databind.ObjectMapper().valueToTree(e.get("payload"));
    var names = new HashSet<>(p.propertyNames());
    String type = e.get("type").toString();
    if (type.equals("correction.completed")) {
      if (!names.equals(Set.of("checkId", "assessmentId", "findingId")))
        throw new IllegalArgumentException();
      for (String k : names) UUID.fromString(p.path(k).asString());
      return;
    }
    if (!Set.of("assessment.completed", "assessment.failed").contains(type)
        || !names.equals(
            Set.of(
                "evaluationId",
                "attemptId",
                "evaluationRevision",
                "submittedRevision",
                "status",
                "scorerVersion",
                "rubricVersion"))) throw new IllegalArgumentException();
    UUID.fromString(p.path("attemptId").asString());
    if (!p.path("evaluationId").asString().equals(e.get("aggregateId"))
        || !p.path("evaluationRevision").isIntegralNumber()
        || p.path("evaluationRevision").asLong()
            != ((Number) e.get("aggregateRevision")).longValue()
        || !p.path("submittedRevision").isIntegralNumber()
        || p.path("submittedRevision").asLong() < 1
        || p.path("scorerVersion").asString("").isBlank()
        || p.path("rubricVersion").asString("").isBlank()
        || !(type.equals("assessment.completed")
            ? p.path("status").asString().equals("COMPLETED")
            : Set.of("FAILED", "REVIEW_NEEDED", "CANCELLED").contains(p.path("status").asString())))
      throw new IllegalArgumentException();
  }

  private void reject(String body, String code) {
    s.db
        .sql("INSERT INTO rejected_events VALUES(:hash,:code,now()) ON CONFLICT DO NOTHING")
        .param("hash", AdaptiveStore.hash(Objects.toString(body, "null-event")))
        .param("code", code)
        .update();
  }

  @Override
  public synchronized void close() {
    metrics.close();
    consumer.close();
  }
}
