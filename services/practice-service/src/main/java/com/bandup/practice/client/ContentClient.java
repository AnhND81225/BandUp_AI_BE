package com.bandup.practice.client;

import com.bandup.practice.exception.PracticeProblem;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ContentClient {
  private final String base, profile;
  private final ObjectMapper mapper;
  private final HttpClient client =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(2))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  public ContentClient(
      @Value("${CONTENT_URL:http://content-service:8082}") String base,
      ObjectMapper mapper,
      @Value("${PROFILE_URL:http://learning-profile-service:8085}") String profile) {
    this.base = base;
    this.mapper = mapper;
    this.profile = profile;
  }

  public List<Map<String, Object>> skills(Jwt jwt) {
    try {
      var response =
          client.send(
              HttpRequest.newBuilder(URI.create(base + "/api/v1/content/skills"))
                  .timeout(Duration.ofSeconds(4))
                  .header("Authorization", "Bearer " + jwt.getTokenValue())
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200 || response.body().length() > 100000)
        throw new IllegalStateException();
      return mapper.readValue(
          response.body(),
          new tools.jackson.core.type.TypeReference<List<Map<String, Object>>>() {});
    } catch (java.io.IOException ex) {
      throw new PracticeProblem(
          HttpStatus.SERVICE_UNAVAILABLE,
          "CONTENT_NOT_AVAILABLE",
          "The language skill registry is unavailable.",
          null);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new PracticeProblem(
          HttpStatus.SERVICE_UNAVAILABLE,
          "CONTENT_NOT_AVAILABLE",
          "The skill lookup was interrupted.",
          null);
    }
  }

  public Map<String, Object> current(Jwt jwt, UUID id, UUID version) {
    try {
      var request =
          HttpRequest.newBuilder(
                  URI.create(base + "/api/v1/content/items/" + id + "?versionId=" + version))
              .timeout(Duration.ofSeconds(4))
              .header("Authorization", "Bearer " + jwt.getTokenValue())
              .GET()
              .build();
      var response = client.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() == 404)
        throw new PracticeProblem(
            HttpStatus.NOT_FOUND,
            "CONTENT_NOT_AVAILABLE",
            "This exact content version is no longer available. Your draft is retained; return to the catalog to select an eligible task.",
            null);
      if (response.statusCode() != 200)
        throw new IllegalStateException("Content lookup unavailable");
      var data =
          mapper.readValue(
              response.body(), new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
      if (!id.toString().equals(data.get("id"))
          || !version.toString().equals(data.get("versionId"))
          || !(data.get("revision") instanceof Number)
          || !(data.get("prompt") instanceof String))
        throw new IllegalStateException("Content response mismatch");
      var snapshot = new LinkedHashMap<String, Object>();
      for (String field :
          List.of(
              "id",
              "versionId",
              "revision",
              "skillId",
              "track",
              "type",
              "language",
              "title",
              "objective",
              "prompt",
              "minutes",
              "minWords",
              "contentHash",
              "taskFingerprint",
              "audioHash",
              "durationMs",
              "questions",
              "writingTask",
              "difficulty",
              "policyVersion",
              "prerequisites")) if (data.containsKey(field)) snapshot.put(field, data.get(field));
      if (data.get("source") instanceof Map<?, ?> source) {
        var safe = new LinkedHashMap<String, Object>();
        for (String field : List.of("id", "label", "attribution"))
          if (source.containsKey(field)) safe.put(field, source.get(field));
        snapshot.put("source", safe);
      }
      return snapshot;
    } catch (PracticeProblem ex) {
      throw ex;
    } catch (java.net.http.HttpTimeoutException ex) {
      throw new PracticeProblem(
          HttpStatus.GATEWAY_TIMEOUT,
          "SERVICE_TIMEOUT",
          "Content verification timed out. Keep your draft and check the current state before retrying.",
          null);
    } catch (Exception ex) {
      if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
      throw new PracticeProblem(
          HttpStatus.SERVICE_UNAVAILABLE,
          "SERVICE_TEMPORARILY_UNAVAILABLE",
          "Content eligibility could not be verified. Your draft is retained; retry a read before submitting.",
          null);
    }
  }

  public tools.jackson.databind.JsonNode exam(Jwt jwt, String track, UUID id) {
    try {
      var response =
          client.send(
              HttpRequest.newBuilder(
                      URI.create(
                          base
                              + "/api/v1/content/exams?track="
                              + URLEncoder.encode(track, java.nio.charset.StandardCharsets.UTF_8)))
                  .timeout(Duration.ofSeconds(4))
                  .header("Authorization", "Bearer " + jwt.getTokenValue())
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) throw new java.io.IOException();
      for (var b : mapper.readTree(response.body()))
        if (id.toString().equals(b.path("id").asString())
            && track.equals(b.path("track").asString())
            && "PUBLISHED".equals(b.path("state").asString())) return b;
      throw new PracticeProblem(
          HttpStatus.CONFLICT, "CONTENT_NOT_AVAILABLE", "Choose an available exam.", null);
    } catch (java.io.IOException | InterruptedException ex) {
      if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
      throw new PracticeProblem(
          HttpStatus.SERVICE_UNAVAILABLE,
          "CONTENT_NOT_AVAILABLE",
          "Could not verify the exam.",
          null);
    }
  }

  public void readiness(Jwt jwt, Map<String, Object> snapshot) {
    var prerequisites = mapper.valueToTree(snapshot.get("prerequisites"));
    if (!prerequisites.isArray() || prerequisites.isEmpty()) return;
    try {
      var request =
          HttpRequest.newBuilder(URI.create(profile + "/api/v1/profile/skills"))
              .timeout(Duration.ofSeconds(4))
              .header("Authorization", "Bearer " + jwt.getTokenValue())
              .GET()
              .build();
      var response = client.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200)
        throw new IllegalStateException("Prerequisite verification unavailable");
      var skills = mapper.readTree(response.body()).path("items");
      for (var prerequisite : prerequisites) {
        boolean qualified = false;
        for (var skill : skills)
          if (skill.path("id").asString().equals(prerequisite.asString()))
            for (var measurement : skill.path("measurements"))
              if (measurement.path("state").asString().equals("MASTERED")
                  && measurement
                      .path("comparisonKey")
                      .asString()
                      .startsWith(snapshot.get("track") + "|")
                  && java.time.Instant.parse(measurement.path("freshUntil").asString())
                      .isAfter(java.time.Instant.now())) qualified = true;
        if (!qualified)
          throw new PracticeProblem(
              HttpStatus.CONFLICT,
              "MASTERY_EVIDENCE_INSUFFICIENT",
              "Complete the reviewed prerequisite skill before starting this assessment. Explanations remain available.",
              null);
      }
    } catch (PracticeProblem ex) {
      throw ex;
    } catch (Exception ex) {
      if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
      throw new PracticeProblem(
          HttpStatus.SERVICE_UNAVAILABLE,
          "SERVICE_TEMPORARILY_UNAVAILABLE",
          "Prerequisite evidence could not be verified. Check your saved skill state before starting this task.",
          null);
    }
  }
}
