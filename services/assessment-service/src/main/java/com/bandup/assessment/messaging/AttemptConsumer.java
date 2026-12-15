package com.bandup.assessment.messaging;

import com.bandup.assessment.persistence.AssessmentStore;
import com.bandup.assessment.privacy.PrivacyGuard;
import java.time.*;
import java.util.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AttemptConsumer implements AutoCloseable {
  private final AssessmentStore s;
  private final Consumer<String, String> consumer;
  private final boolean enabled;
  private final io.micrometer.core.instrument.binder.kafka.KafkaClientMetrics metrics;

  AttemptConsumer(
      AssessmentStore s,
      @Value("${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}") String brokers,
      @Value("${bandup.consumer.enabled:true}") boolean enabled,
      @Value("${KAFKA_SECURITY_PROTOCOL:PLAINTEXT}") String protocol,
      @Value("${KAFKA_SASL_MECHANISM:SCRAM-SHA-512}") String mechanism,
      @Value("${KAFKA_SASL_JAAS_CONFIG:}") String jaas,
      io.micrometer.core.instrument.MeterRegistry registry) {
    this.s = s;
    this.enabled = enabled;
    var p = new Properties();
    p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, brokers);
    p.put(ConsumerConfig.GROUP_ID_CONFIG, "bandup-assessment-v1");
    p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
    p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    p.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 10);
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
    consumer.subscribe(
        List.of(
            "bandup.practice.events.v1",
            "bandup.practice.events.v2",
            "bandup.practice.events.v3",
            "bandup.practice.events.v4"));
  }

  @Scheduled(fixedDelayString = "${bandup.consumer.delay-ms:1000}")
  void tick() {
    if (enabled) poll();
  }

  public synchronized void poll() {
    try {
      for (var record : consumer.poll(Duration.ofMillis(100))) {
        accept(record.value(), record.key());
        consumer.commitSync(
            Map.of(
                new org.apache.kafka.common.TopicPartition(record.topic(), record.partition()),
                new OffsetAndMetadata(record.offset() + 1)),
            Duration.ofSeconds(3));
      }
    } catch (org.apache.kafka.common.KafkaException
        | org.springframework.dao.DataAccessException ex) {
      try {
        var offsets = consumer.committed(consumer.assignment(), Duration.ofSeconds(3));
        for (var partition : consumer.assignment()) {
          var offset = offsets.get(partition);
          if (offset == null) consumer.seekToBeginning(List.of(partition));
          else consumer.seek(partition, offset.offset());
        }
      } catch (org.apache.kafka.common.KafkaException ignored) {
      }
      org.slf4j.LoggerFactory.getLogger(AttemptConsumer.class)
          .warn("Assessment event retained: type={}", ex.getClass().getSimpleName());
    }
  }

  public boolean accept(String body, String key) {
    Map<String, Object> event;
    UUID eventId, attempt;
    String owner, type;
    long revision;
    try {
      if (body.length() > 16000) throw new IllegalArgumentException();
      event = s.parse(body);
      eventId = UUID.fromString(event.get("eventId").toString());
      owner = event.get("ownerId").toString();
      attempt = UUID.fromString(event.get("aggregateId").toString());
      revision = ((Number) event.get("aggregateRevision")).longValue();
      var payload = s.json.valueToTree(event.get("payload"));
      type = payload.path("contentType").asString();
      if (!event
              .keySet()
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
          || !new HashSet<>(payload.propertyNames())
              .equals(
                  Set.of(
                      "attemptId",
                      "contentId",
                      "contentVersionId",
                      "contentVersion",
                      "skillId",
                      "track",
                      "contentType",
                      "mode",
                      "policyVersion"))) throw new IllegalArgumentException();
      Instant.parse(event.get("occurredAt").toString());
      UUID.fromString(event.get("correlationId").toString());
      UUID.fromString(payload.path("contentId").asString());
      UUID.fromString(payload.path("contentVersionId").asString());
      if (!s.json.valueToTree(event.get("aggregateRevision")).isIntegralNumber()
          || !payload.path("contentVersion").isIntegralNumber()
          || payload.path("contentVersion").asLong() < 1
          || payload.path("skillId").asString("").isBlank()
          || payload.path("skillId").asString().length() > 80
          || !Set.of("Academic", "General Training").contains(payload.path("track").asString()))
        throw new IllegalArgumentException();
      if (!"attempt.submitted".equals(event.get("type"))
          || !Integer.valueOf(
                  "LISTENING".equals(type)
                      ? 4
                      : "READING".equals(type)
                          ? 3
                          : Set.of("DIAGNOSTIC", "TRANSFER").contains(type) ? 2 : 1)
              .equals(event.get("schemaVersion"))
          || (Set.of("LISTENING", "READING").contains(type)
              && (!type.toLowerCase(Locale.ROOT).equals(payload.path("skillId").asString())
                  || !"INDEPENDENT".equals(payload.path("mode").asString())))
          || owner.isBlank()
          || owner.length() > 255
          || !owner.equals(key)
          || revision < 1
          || !attempt.toString().equals(payload.path("attemptId").asString())
          || !Set.of(
                  "WRITING_TASK_1",
                  "WRITING_TASK_2",
                  "DIAGNOSTIC",
                  "TRANSFER",
                  "READING",
                  "LISTENING")
              .contains(type)
          || !Set.of("GUIDED", "INDEPENDENT").contains(payload.path("mode").asString())
          || !(Set.of("DIAGNOSTIC", "TRANSFER", "READING", "LISTENING").contains(type)
                  ? "exact-choice-v1"
                  : "writing-practice-v1")
              .equals(payload.path("policyVersion").asString()))
        throw new IllegalArgumentException();
    } catch (RuntimeException ex) {
      s.db
          .sql(
              "INSERT INTO rejected_events VALUES(:hash,'EVENT_SCHEMA_INVALID',now()) ON CONFLICT DO NOTHING")
          .param("hash", AssessmentStore.hash(Objects.toString(body, "null-event")))
          .update();
      return false;
    }
    if (PrivacyGuard.erased(s.db, owner)) return false;
    return Boolean.TRUE.equals(
        s.tx.execute(status -> {
          if (s.db
                  .sql(
                      "INSERT INTO processed_events(event_id,attempt_id,aggregate_revision) VALUES(:id,:attempt,:revision) ON CONFLICT DO NOTHING")
                  .param("id", eventId)
                  .param("attempt", attempt)
                  .param("revision", revision)
                  .update()
              == 0) return false;
          String rubric =
              Set.of("DIAGNOSTIC", "TRANSFER", "READING", "LISTENING").contains(type)
                  ? "exact-choice-v1"
                  : type.equals("WRITING_TASK_1") ? "writing-task1-v1" : "writing-task2-v1";
          UUID evaluation = UUID.randomUUID();
          int created =
              s.db
                  .sql(
                      "INSERT INTO evaluation(id,owner_id,attempt_id,submitted_revision,scorer_version,rubric_version,status) VALUES(:id,:owner,:attempt,:revision,:scorer,:rubric,'QUEUED') ON CONFLICT DO NOTHING")
                  .param("id", evaluation)
                  .param("owner", owner)
                  .param("attempt", attempt)
                  .param("revision", revision)
                  .param(
                      "scorer",
                      rubric.equals("exact-choice-v1")
                          ? ("LISTENING".equals(type)
                              ? "listening-exact-choice-v1"
                              : "READING".equals(type)
                                  ? "reading-exact-choice-v1"
                                  : "objective-exact-choice-v1")
                          : "grounded-writing-v1")
                  .param("rubric", rubric)
                  .update();
          if (created == 1)
            s.db
                .sql("INSERT INTO assessment_job(id,evaluation_id) VALUES(:id,:evaluation)")
                .param("id", UUID.randomUUID())
                .param("evaluation", evaluation)
                .update();
          return created == 1;
        }));
  }

  @Override
  public synchronized void close() {
    metrics.close();
    consumer.close();
  }
}
