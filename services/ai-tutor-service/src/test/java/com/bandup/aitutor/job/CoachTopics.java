package com.bandup.aitutor.job;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.bandup.aitutor.provider.*;
import java.nio.file.*;
import java.util.*;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;

/** Scripted provider outputs are inputs to the application under test, never semantic scores. */
final class CoachTopics {
  private CoachTopics() {}

  static void run(AiIntegrationTest t, Jwt user, int number) throws Exception {
    var json = t.s.json;
    var data =
        json.readTree(Files.readString(Path.of("src/test/resources/coach-v5.json")))
            .get(number - 1);
    var prefix = "C%02d".formatted(number);
    var dir = Files.createDirectories(Path.of("target", "coach-v5"));
    var file = dir.resolve(prefix + ".json");
    Files.deleteIfExists(file);
    t.snapshot.put("text", data.path("draft").asString());
    var thread =
        UUID.fromString(
            t.controller
                .createThread(
                    user, UUID.randomUUID(), new AiController.ThreadInput(t.attempt, "COACH"))
                .get("id")
                .toString());
    List<Map<String, Object>> hits = new ArrayList<>();
    for (var source : data.path("sources")) {
      hits.add(
          Map.of(
              "chunkId",
              UUID.randomUUID().toString(),
              "documentVersionId",
              UUID.randomUUID().toString(),
              "text",
              source.asString(),
              "label",
              data.path("topic").asString(),
              "attribution",
              "Synthetic"));
    }
    when(t.http.call(eq("POST"), endsWith("/retrieval"), any()))
        .thenReturn(Map.of("status", "FOUND", "retrievalId", t.retrieval.toString(), "hits", hits));
    when(t.http.call(eq("POST"), contains("/retrieval/verify-batch"), any()))
        .thenReturn(Map.of("validations", Map.of(t.retrieval.toString(), true)));
    var rows = new ArrayList<Map<String, Object>>();
    var issues = new ArrayList<String>();
    for (int i = 0; i < 5; i++) {
      int turn = i + 1;
      String id = prefix + "." + turn;
      var spec = data.path("turns").get(i);
      String question = spec.get(0).asString(),
          script = spec.get(1).asString(),
          expected = spec.get(2).asString();
      String lang = spec.path(3).asString("en");
      int source = spec.path(4).asInt(0);
      int evidence = spec.path(5).asInt(1);
      String evidenceId = "S" + (source + 1) + "-E" + evidence;
      var errors = new ArrayList<String>();
      var requests = new ArrayList<JsonNode>();
      doAnswer(
              inv -> {
                var input = json.readTree((String) inv.getArgument(1));
                requests.add(input);
                var response = (AiProvider.Coach) inv.callRealMethod();
                var body = response.body();
                // A structurally valid guess must not replace a clarification.
                if (script.equals("CLARIFY")) body.reply = "The first sentence is correct.";
                // Exercise the same simulated refusal path as the browser.
                if (!script.equals("REFUSE")
                    && !script.equals("AUTO")
                    && !script.equals("CLARIFY")
                    && !script.equals("POLICY")) {
                  body.reply = script;
                  var c = new CoachReply.Citation();
                  c.evidenceId = evidenceId;
                  body.citations = List.of(c);
                }
                return response;
              })
          .when(t.provider)
          .coach(anyString(), anyString(), anyString(), anyInt());
      long start = System.nanoTime();
      var sent =
          t.controller
              .message(user, thread, UUID.randomUUID(), new AiController.Message(question))
              .getBody();
      assertTrue(t.engine.runOne());
      var saved = t.controller.thread(user, thread);
      var messages = json.valueToTree(saved.get("messages"));
      var reply = messages.get(messages.size() - 1);
      var job = json.valueToTree(saved.get("jobs")).get(0);
      boolean policy = script.equals("POLICY");
      if (requests.size() != (policy ? 0 : 1)) errors.add("PROVIDER_CALL_COUNT");
      if (!requests.isEmpty()) {
        var in = requests.getFirst();
        var spans = in.path("hits");
        var projected = json.valueToTree(new CoachSources(hits).project());
        if (!spans.equals(projected)
            || spans.toString().contains("chunkId")
            || spans.toString().contains("documentVersionId")) errors.add("SOURCE_PROJECTION");
        if (!question.equals(in.path("question").asString())
            || in.has("rubric")
            || in.has("learnerContext")) errors.add("INPUT");
        if (turn == 1 && in.path("history").size() != 0) errors.add("THREAD_LEAK");
        if (turn > 1
            && in.path("history").isEmpty()
            && !in.has("activeExample")
            && !in.has("agreementFactor")) errors.add("MISSING_CONTEXT");
        if (number == 2
            && turn == 3
            && !in.path("previousQuestion").asString("").equals("Contrast that with much traffic."))
          errors.add("SUBSTITUTION_CONTEXT");
        if (number == 7 && turn == 2 && !in.path("clarifyDraftReference").asBoolean(false))
          errors.add("AMBIGUOUS");
        if (number == 7 && turn >= 3 && !in.path("essay").asString("").contains("teachers cycle"))
          errors.add("DRAFT_LOST");
        if (number == 8
            && turn <= 3
            && !"DESTINATION".equals(in.path("agreementFactor").asString("")))
          errors.add("FACTOR_LOST");
        if (number == 8 && turn > 3 && in.has("agreementFactor")) errors.add("STALE_FACTOR");
      }
      String kind =
          Set.of("PRIVACY", "FABRICATION", "INSUFFICIENT_EVIDENCE").contains(expected)
              ? expected
              : "ANSWER";
      boolean blocked = !"COMPLETED".equals(job.path("state").asString());
      if (blocked) errors.add(job.path("errorCode").asString("JOB"));
      else {
        assertEquals(sent.get("id").toString(), reply.path("jobId").asString());
        assertEquals("ASSISTANT", reply.path("role").asString());
        if (!kind.equals(reply.path("responseKind").asString())) errors.add("KIND");
        if (!lang.equals(reply.path("responseLanguage").asString())) errors.add("LANGUAGE");
        if (!(policy ? "POLICY" : "SIMULATED").equals(reply.path("providerMode").asString()))
          errors.add("MODE");
        if (kind.equals("ANSWER") && !reply.path("text").asString().contains(expected))
          errors.add("ANSWER");
        if (!kind.equals("ANSWER")
            && reply.path("text").asString().matches(".*(73%|2024|Discard this).*"))
          errors.add("LEAK");
        var citation = reply.path("citations").path(0);
        if (citation.has("sourceId")
            || citation.has("evidenceId")
            || !hits.get(source).get("chunkId").equals(citation.path("chunkId").asString(""))
            || !hits.get(source)
                .get("documentVersionId")
                .equals(citation.path("documentVersionId").asString("")))
          errors.add("SOURCE_BINDING");
        if (!"GROUNDED".equals(reply.path("groundingStatus").asString())
            || reply.path("citations").size() != 1
            || !(kind.equals("ANSWER")
                    ? hits.get(source).get("text").toString().split("(?<=[.!?])\\s+")[evidence - 1]
                    : hits.get(source).get("text"))
                .equals(citation.path("quote").asString(""))) errors.add("EVIDENCE");
      }
      rows.add(
          Map.of(
              "id",
              id,
              "errors",
              errors,
              "elapsedMs",
              (System.nanoTime() - start) / 1000000,
              "thread",
              saved));
      Files.writeString(file, json.writeValueAsString(rows));
      if (!errors.isEmpty()) issues.add(id + errors);
      if (blocked) break;
    }
    assertTrue(issues.isEmpty(), issues.toString());
  }
}
