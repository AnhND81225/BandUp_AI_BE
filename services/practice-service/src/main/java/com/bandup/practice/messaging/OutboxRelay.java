package com.bandup.practice.messaging;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
public class OutboxRelay implements AutoCloseable {
  public static final String TOPIC = "bandup.practice.events.v1";
  private final JdbcClient db;
  private final TransactionTemplate tx;
  private final Producer<String, String> producer;
  private final ObjectMapper mapper;
  private final boolean enabled;

  OutboxRelay(
      JdbcClient db,
      org.springframework.transaction.PlatformTransactionManager manager,
      ObjectMapper mapper,
      @Value("${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}") String brokers,
      @Value("${bandup.outbox.enabled:true}") boolean enabled,
      @Value("${KAFKA_SECURITY_PROTOCOL:PLAINTEXT}") String protocol,
      @Value("${KAFKA_SASL_MECHANISM:SCRAM-SHA-512}") String mechanism,
      @Value("${KAFKA_SASL_JAAS_CONFIG:}") String jaas) {
    this.db = db;
    this.tx = new TransactionTemplate(manager);
    this.mapper = mapper;
    this.enabled = enabled;
    var props = new Properties();
    props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, brokers);
    props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
    props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
    props.put(ProducerConfig.ACKS_CONFIG, "all");
    props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
    props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 3000);
    props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 8000);
    props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 2000);
    props.put(ProducerConfig.RETRIES_CONFIG, 3);
    props.put("security.protocol", protocol);
    props.put("ssl.endpoint.identification.algorithm", "https");
    if (protocol.startsWith("SASL")) {
      props.put("sasl.mechanism", mechanism);
      props.put("sasl.jaas.config", jaas);
    }
    producer = new KafkaProducer<>(props);
  }

  @Scheduled(fixedDelayString = "${bandup.outbox.delay-ms:2000}")
  void publish() {
    if (!enabled) return;
    try {
      for (int i = 0; i < 10; i++) if (!publishOne()) break;
    } catch (org.springframework.dao.DataAccessException ex) {
      org.slf4j.LoggerFactory.getLogger(OutboxRelay.class)
          .warn("Outbox storage unavailable: type={}", ex.getClass().getSimpleName());
    }
  }

  public boolean publishOne() {
    UUID lease = UUID.randomUUID();
    Map<String, Object> claim =
        tx.execute(status -> {
          var row =
              db.sql(
                      "SELECT id,envelope::text FROM outbox_event WHERE state='PENDING' AND next_attempt_at<=now() AND (lease_until IS NULL OR lease_until<now()) ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED")
                  .query()
                  .listOfRows();
          if (row.isEmpty()) return null;
          db.sql(
                  "UPDATE outbox_event SET lease_id=:lease,lease_until=now()+interval '30 seconds',attempts=attempts+1 WHERE id=:id")
              .param("lease", lease)
              .param("id", row.getFirst().get("id"))
              .update();
          return row.getFirst();
        });
    if (claim == null) return false;
    UUID id = (UUID) claim.get("id");
    String envelope = (String) claim.get("envelope");
    try {
      var body = mapper.readTree(envelope);
      // Broker IO occurs after the short claim transaction has committed.
      producer
          .send(
              new ProducerRecord<>(
                  body.path("type").asString().equals("correction.completed")
                      ? "bandup.practice.corrections.v1"
                      : body.path("schemaVersion").asInt() == 4
                          ? "bandup.practice.events.v4"
                          : body.path("schemaVersion").asInt() == 3
                              ? "bandup.practice.events.v3"
                              : body.path("schemaVersion").asInt() == 2
                                  ? "bandup.practice.events.v2"
                                  : TOPIC,
                  body.get("ownerId").asString(),
                  envelope))
          .get(10, TimeUnit.SECONDS);
      db.sql(
              "UPDATE outbox_event SET state='DELIVERED',delivered_at=now(),lease_id=NULL,lease_until=NULL,error_code=NULL WHERE id=:id AND lease_id=:lease")
          .param("id", id)
          .param("lease", lease)
          .update();
    } catch (Exception ex) {
      if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
      Throwable cause =
          ex instanceof java.util.concurrent.ExecutionException && ex.getCause() != null
              ? ex.getCause()
              : ex;
      boolean permanent =
          cause instanceof org.apache.kafka.common.errors.RecordTooLargeException
              || cause instanceof org.apache.kafka.common.errors.SerializationException
              || cause instanceof tools.jackson.core.JacksonException;
      db.sql(
              "UPDATE outbox_event SET state=:state,lease_id=NULL,lease_until=NULL,error_code=:code,next_attempt_at=now()+make_interval(secs=>least(60,power(2,least(attempts,5))::int)) WHERE id=:id AND lease_id=:lease")
          .param("state", permanent ? "FAILED" : "PENDING")
          .param("code", permanent ? "OUTBOX_PUBLICATION_REJECTED" : "OUTBOX_BROKER_UNAVAILABLE")
          .param("id", id)
          .param("lease", lease)
          .update();
      org.slf4j.LoggerFactory.getLogger(OutboxRelay.class)
          .warn(
              "Outbox publication deferred: permanent={}, type={}",
              permanent,
              cause.getClass().getSimpleName());
    }
    return true;
  }

  @Override
  public void close() {
    producer.close(Duration.ofSeconds(2));
  }
}
