package com.bandup.practice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile({"staging", "prod"})
public class StagingSafety {
  StagingSafety(
      @Value("${KAFKA_SECURITY_PROTOCOL:PLAINTEXT}") String protocol,
      @Value("${KAFKA_SASL_JAAS_CONFIG:}") String jaas,
      @Value("${KAFKA_ACL_REVIEWED:false}") boolean reviewed) {
    validate(protocol, jaas, reviewed);
  }

  public static void validate(String protocol, String jaas, boolean reviewed) {
    if (!"SASL_SSL".equals(protocol) || jaas.isBlank() || !reviewed)
      throw new IllegalStateException(
          "Staging requires authenticated TLS Kafka and reviewed producer/topic ACLs");
  }
}
