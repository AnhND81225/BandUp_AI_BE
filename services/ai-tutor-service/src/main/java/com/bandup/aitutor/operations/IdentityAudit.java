package com.bandup.aitutor.operations;

import com.bandup.aitutor.persistence.AiStore;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/** Durable receipts and completed-request checks for delegated identity operations. */
@Component
class IdentityAudit {
  private final AiStore store;

  IdentityAudit(AiStore store) {
    this.store = store;
  }

  record Receipt(
      @NotNull UUID requestId,
      @NotNull UUID target,
      @NotNull
          @Pattern(
              regexp =
                  "ADMIN|AI_VIEWER|AI_OPERATOR|AI_BUDGET_MANAGER|KNOWLEDGE_AUTHOR|KNOWLEDGE_REVIEWER|KNOWLEDGE_PUBLISHER")
          String role,
      @NotNull Boolean granted,
      Boolean observedGranted,
      @NotBlank @Size(max = 500) String reason,
      @NotNull @Pattern(regexp = "REQUESTED|VERIFIED|CHECK_REQUIRED") String phase) {}

  Map<String, Object> append(Jwt actor, Receipt input) {
    var time = actor.getClaim("auth_time");
    long now = java.time.Instant.now().getEpochSecond();
    if (!(time instanceof Number n)
        || n.longValue() < now - 300
        || n.longValue() > now + 30
        || !java.util.Arrays.asList(
                actor.getClaimAsString("scope") == null
                    ? new String[0]
                    : actor.getClaimAsString("scope").split(" "))
            .contains("kc-admin-api")
        || !"bandup-bff".equals(actor.getClaimAsString("azp")))
      throw AiStore.error(403, "ACCESS_DENIED", "Verify your identity before managing access.");
    if ((!"CHECK_REQUIRED".equals(input.phase()) && input.observedGranted() == null)
        || ("VERIFIED".equals(input.phase()) && !input.granted().equals(input.observedGranted())))
      throw AiStore.error(
          400, "REQUEST_MALFORMED", "Verified audit receipts require the observed grant state.");
    UUID key =
        UUID.nameUUIDFromBytes(
            ("identity:" + input.requestId() + ":" + input.phase())
                .getBytes(StandardCharsets.UTF_8));
    var receipt =
        store.command(
            actor.getSubject(),
            key,
            "IDENTITY_ACCESS_AUDIT",
            input,
            () -> {
              var metadata =
                  new LinkedHashMap<String, Object>(
                      Map.of(
                          "requestId",
                          input.requestId(),
                          "role",
                          input.role(),
                          "granted",
                          input.granted()));
              if (input.observedGranted() != null)
                metadata.put("observedGranted", input.observedGranted());
              store.audit(
                  actor.getSubject(),
                  "IDENTITY_ROLE_" + input.phase(),
                  input.target(),
                  input.reason(),
                  metadata);
              return Map.of("requestId", input.requestId(), "phase", input.phase());
            });
    var terminal =
        store
            .db
            .sql(
                "SELECT action FROM admin_audit_event WHERE actor_id=:actor AND target_id=:target "
                    + "AND metadata->>'requestId'=:request AND action IN ('IDENTITY_ROLE_VERIFIED','IDENTITY_ROLE_CHECK_REQUIRED') "
                    + "ORDER BY created_at DESC LIMIT 1")
            .param("actor", actor.getSubject())
            .param("target", input.target().toString())
            .param("request", input.requestId().toString())
            .query(String.class)
            .optional();
    return Map.of(
        "requestId",
        receipt.get("requestId"),
        "phase",
        input.phase(),
        "outcome",
        terminal.map(action -> action.substring("IDENTITY_ROLE_".length())).orElse("REQUESTED"));
  }
}
