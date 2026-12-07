package com.bandup.profile.privacy;

import static com.bandup.profile.persistence.AdaptiveStore.error;

import com.bandup.profile.client.ServiceHttp;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.ObjectMapper;

@RestController
public class PrivacyDownloadController {
  private final PrivacyService privacy;
  private final ServiceHttp http;
  private final ObjectMapper json;
  private final Map<String, String> sources;
  private final Semaphore slot = new Semaphore(1);

  PrivacyDownloadController(
      PrivacyService privacy,
      ServiceHttp http,
      ObjectMapper json,
      @Value("${PROFILE_URL:http://learning-profile-service:8085}") String profile,
      @Value("${PRACTICE_URL:http://practice-service:8083}") String practice,
      @Value("${ASSESSMENT_URL:http://assessment-service:8084}") String assessment,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai,
      @Value("${CONTENT_URL:http://content-service:8082}") String content) {
    this.privacy = privacy;
    this.http = http;
    this.json = json;
    sources =
        new TreeMap<>(
            Map.of(
                "profile",
                profile + "/internal/profile/privacy/export",
                "practice",
                practice + "/internal/practice/privacy/export",
                "assessment",
                assessment + "/internal/assessments/privacy/export",
                "ai",
                ai + "/internal/ai/privacy/export",
                "content",
                content + "/internal/content/privacy/export"));
  }

  @GetMapping("/api/v1/profile/privacy/requests/{id}/export")
  @PreAuthorize("hasRole('LEARNER')")
  ResponseEntity<StreamingResponseBody> download(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    if (!slot.tryAcquire())
      throw error(
          429, "PRIVACY_EXPORT_BUSY", "An interactive export is running. Retry this read later.");
    final UUID lease;
    try {
      lease = privacy.beginExport(jwt, id);
    } catch (RuntimeException failure) {
      slot.release();
      throw failure;
    }
    var identity = new LinkedHashMap<String, Object>();
    for (String key :
        List.of(
            "sub",
            "email",
            "email_verified",
            "given_name",
            "family_name",
            "name",
            "preferred_username",
            "locale",
            "zoneinfo")) if (jwt.getClaims().containsKey(key)) identity.put(key, jwt.getClaim(key));
    StreamingResponseBody body =
        output -> {
          long deadline = System.nanoTime() + 120_000_000_000L;
          long bytes = 0, records = 0;
          try {
            bytes +=
                write(
                    output,
                    Map.of(
                        "service",
                        "identity",
                        "resource",
                        "current-identity-claims",
                        "data",
                        identity));
            for (var source : sources.entrySet()) {
              var base = new LinkedHashMap<String, Object>();
              base.put("requestId", id);
              base.put("leaseId", lease);
              var metadata = http.call("POST", source.getValue(), base);
              if (!(metadata.get("resources") instanceof List<?> resources))
                throw new IOException("EXPORT_SCHEMA_INVALID");
              for (Object resource : resources) {
                if (!(resource instanceof String name) || !name.matches("[a-z-]{1,80}"))
                  throw new IOException("EXPORT_SCHEMA_INVALID");
                String cursor = null;
                do {
                  if (System.nanoTime() > deadline || bytes > 20_000_000 || records >= 10000)
                    throw new IOException("EXPORT_INTERACTIVE_LIMIT");
                  var request = new LinkedHashMap<>(base);
                  request.put("resource", name);
                  request.put("cursor", cursor);
                  var page = http.call("POST", source.getValue(), request);
                  if (!(page.get("items") instanceof List<?> rows) || rows.size() > 1)
                    throw new IOException("EXPORT_SCHEMA_INVALID");
                  for (Object row : rows) {
                    bytes +=
                        write(
                            output,
                            Map.of("service", source.getKey(), "resource", name, "data", row));
                    records++;
                  }
                  Object next = page.get("nextCursor");
                  if (next != null
                      && (!(next instanceof String)
                          || next.equals(cursor)
                          || ((String) next).length() > 600))
                    throw new IOException("EXPORT_CURSOR_INVALID");
                  cursor = (String) next;
                } while (cursor != null);
              }
            }
            if (bytes > 20_000_000) throw new IOException("EXPORT_INTERACTIVE_LIMIT");
            privacy.exportGenerated(jwt.getSubject(), id, lease);
            write(
                output,
                Map.of(
                    "exportComplete",
                    true,
                    "requestId",
                    id,
                    "records",
                    records + 1,
                    "generatedAt",
                    Instant.now().toString(),
                    "consistency",
                    "Owned learning records read at each service/page timestamp; no global snapshot claimed.",
                    "retainedScope",
                    "Keycloak security history, operational audit, shared licensed provenance and retained backup/broker copies require controlled review; no credentials or runtime keys are exported."));
          } catch (RuntimeException failure) {
            throw new IOException("EXPORT_DEPENDENCY_FAILED");
          } finally {
            try {
              privacy.releaseExport(id, lease);
            } finally {
              slot.release();
            }
          }
        };
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("application/x-ndjson"))
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename=bandup-learning-data-" + id + ".jsonl")
        .cacheControl(CacheControl.noStore())
        .body(body);
  }

  private int write(OutputStream output, Object body) throws IOException {
    byte[] bytes = (json.writeValueAsString(body) + "\n").getBytes(StandardCharsets.UTF_8);
    if (bytes.length > 950000) throw new IOException("EXPORT_RECORD_TOO_LARGE");
    output.write(bytes);
    output.flush();
    return bytes.length;
  }
}
