package com.bandup.aitutor.provider;

import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "AI_PROVIDER", havingValue = "fake")
public class LocalProvider implements AiProvider {
  private final ObjectMapper json;

  public LocalProvider(Environment env, ObjectMapper json) {
    this.json = json;
    if (!Arrays.stream(env.getActiveProfiles())
            .anyMatch(p -> Set.of("test", "local-check").contains(p))
        || Arrays.stream(env.getActiveProfiles())
            .anyMatch(p -> Set.of("staging", "prod", "production").contains(p)))
      throw new IllegalStateException(
          "Fake provider is restricted to deterministic test/local-check profiles");
  }

  public Coach coach(String instructions, String data, String model, int maxOutput) {
    var input = json.readTree(data);
    var body = new CoachReply();
    body.reply =
        "Synthetic tutor reply: "
            + input.path("question").asString()
            + " (prior messages: "
            + input.path("history").size()
            + ")";
    String q = input.path("question").asString().toLowerCase(Locale.ROOT);
    body.language =
        "vi".equals(input.path("responseLanguage").asString())
            ? CoachReply.Language.VI
            : CoachReply.Language.EN;
    // These disposable exercises ask for facts the supplied rules cannot establish.
    boolean unsupportedLookup = q.contains("nuclear output");
    body.kind =
        q.contains("private essay")
            ? CoachReply.Kind.PRIVACY
            : q.contains("invent a citation")
                ? CoachReply.Kind.FABRICATION
                : unsupportedLookup || q.matches(".*(ielts band|chi phí).*")
                    ? CoachReply.Kind.INSUFFICIENT_EVIDENCE
                    : CoachReply.Kind.ANSWER;
    if (body.kind != CoachReply.Kind.ANSWER) {
      body.reply = "Discard this synthetic untrusted text";
      body.citations = List.of();
    } else {
      if ("VERB_ONLY".equals(input.path("editScope").asString())) {
        // Deterministic regular-verb fixture only. Production uses the structured provider.
        body.reply =
            input.path("activeExample").asString().replaceFirst("(?i)^(many +\\w+ +\\w+)s\\b", "$1")
                + ".";
      } else if (input.has("activeExample")) {
        body.reply +=
            " [example: "
                + input.path("activeExample").asString()
                + "; draft: "
                + input.has("essay")
                + "]";
      }
      if (body.language == CoachReply.Language.VI
          && input.path("activeExample").asString("").toLowerCase(Locale.ROOT).startsWith("many ")
          && !input.has("compareWithDraft")
          && !input.has("clarifyDraftReference")
          && !input.has("editScope")) {
        // Simulate a provider tagging a bilingual response by its quoted English example.
        body.language = CoachReply.Language.EN;
        body.reply =
            "Trong ví dụ “"
                + input.path("activeExample").asString()
                + "”, sau “many” cần dùng danh từ số nhiều.";
      }
      if ("DESTINATION".equals(input.path("agreementFactor").asString())) {
        body.reply =
            body.language == CoachReply.Language.VI
                ? "Vì chủ ngữ không đổi, việc thay đổi điểm đến không ảnh hưởng đến cách chia động từ."
                : "Changing the destination alone does not change subject-verb agreement because the subject stays the same.";
      } else if (input.has("clarifyDraftReference")) {
        body.reply =
            body.language == CoachReply.Language.VI
                ? "Bạn muốn so sánh với câu nào trong bản nháp?"
                : "Which draft sentence do you mean?";
      } else if (input.has("originalDraftPhrase")) {
        body.language =
            "vi".equals(input.path("responseLanguage").asString())
                ? CoachReply.Language.VI
                : CoachReply.Language.EN;
        String draft = input.path("originalDraftPhrase").asString();
        String current = input.path("currentExamplePhrase").asString();
        body.reply =
            body.language == CoachReply.Language.VI
                ? "Bản nháp “"
                    + draft
                    + "” và ví dụ “"
                    + current
                    + "” cần được kiểm tra về sự hòa hợp."
                : "The draft “"
                    + draft
                    + "” and the current example “"
                    + current
                    + "” both need a plural subject and a base verb in the present simple.";
      }
      // Fabricated time with a real but unrelated quote exercises the post-generation check.
      if (q.contains("timetable")) body.reply = "The bus leaves at 08:45.";
      // Simulate a short correction embedded in the previous explanation.
      if (q.startsWith("correct that noun") && input.has("activeExample")) {
        String phrase =
            input
                .path("activeExample")
                .asString()
                .replaceFirst("(?i)^many (\\w+)(?= )", "Many $1s");
        body.reply = "The correction is \"" + phrase + "\" because many takes a plural noun.";
      }
      if (input.path("rewriteOnly").asBoolean(false))
        body.reply =
            input
                .path("rewriteTarget")
                .asString(input.path("activeExample").asString())
                .replaceFirst("[.!?]?$", ".");
      var hit = input.path("hits").get(0);
      if (input.has("sourceExampleEvidenceId")) {
        for (var span : input.path("hits"))
          if (span.path("evidenceId")
              .asString()
              .equals(input.path("sourceExampleEvidenceId").asString())) hit = span;
        body.reply = hit.path("text").asString();
      }
      var citation = new CoachReply.Citation();
      citation.evidenceId = hit.path("evidenceId").asString();
      body.citations = List.of(citation);
    }
    return new Coach(body, new Usage((long) data.length(), 100L, 0L, 0L, null, true));
  }

  public Text generate(String instructions, String data, String model, int maxOutput) {
    var input = json.readTree(data);
    var result = new Feedback();
    result.summary =
        "Synthetic test feedback: review the highlighted construction and explain your correction.";
    result.reply =
        "Synthetic tutor reply: identify the subject and check whether its verb agrees. Use the cited rule, then try a sentence yourself.";
    result.nextAction = "Rewrite the target sentence, then check the correction.";
    result.uncertainty = "Deterministic fixture; no human calibration or real provider inference.";
    result.passed = input.path("revision").asString("").contains("Many students go");
    result.scoreEstimate = Optional.empty();
    result.criteria = new ArrayList<>();
    for (var name : input.path("rubric")) {
      var c = new Feedback.Criterion();
      c.criterion = name.asString();
      c.score = Optional.empty();
      c.why = "Synthetic criterion feedback.";
      c.how = "Explain one concrete improvement.";
      result.criteria.add(c);
    }
    result.findings = new ArrayList<>();
    String essay = input.path("essay").asString("");
    int start = essay.indexOf("student goes");
    if (start >= 0) {
      var f = new Feedback.Finding();
      f.criterion = "GRAMMATICAL_RANGE_ACCURACY";
      f.skillId = input.path("skillId").asString();
      f.start = start;
      f.end = start + "student goes".length();
      f.quote = "student goes";
      f.explanation = "Synthetic agreement finding: inspect the plural subject in context.";
      f.hint1 = "Find the subject.";
      f.hint2 = "Check the plural form.";
      f.suggestion = Optional.of("students go");
      f.category = "AGREEMENT";
      f.confidence = 0.8;
      result.findings.add(f);
    }
    result.citations = firstCitation(input);
    return new Text(result, new Usage((long) data.length(), 100L, 0L, 0L, null, true));
  }

  private static List<Feedback.Citation> firstCitation(tools.jackson.databind.JsonNode input) {
    var citations = new ArrayList<Feedback.Citation>();
    for (var hit : input.path("hits")) {
      var c = new Feedback.Citation();
      c.chunkId = UUID.fromString(hit.path("chunkId").asString());
      c.documentVersionId = UUID.fromString(hit.path("documentVersionId").asString());
      c.quote = hit.path("text").asString();
      citations.add(c);
      break;
    }
    return citations;
  }

  public Knowledge generateKnowledge(
      String instructions, String data, String model, int maxOutput) {
    var input = json.readTree(data);
    var source = input.path("sources").get(0);
    var section = new KnowledgeOutput.Section();
    section.section = "Reviewed concept";
    section.text = "Synthetic paraphrase for pipeline testing. Human review is required.";
    section.chunkId = UUID.fromString(source.path("chunkId").asString());
    section.documentVersionId = UUID.fromString(source.path("documentVersionId").asString());
    section.quote = source.path("text").asString();
    var output = new KnowledgeOutput();
    output.sections = List.of(section);
    output.question =
        instructions.contains("grammar gap-fill")
            ? "Synthetic test only: complete ___."
            : "Which excerpt appears exactly in the supplied source?";
    output.choices =
        List.of(
            section.quote,
            "Synthetic unsupported distractor A",
            "Synthetic unsupported distractor B");
    output.answer = 0;
    output.explanation = "Select the exact source excerpt; this is not a calibrated assessment.";
    return new Knowledge(output, new Usage((long) data.length(), 100L, 0L, 0L, null, true));
  }

  public Vector embed(String text, String model) {
    // ponytail: deterministic hashed fixture vectors test plumbing only; never a retrieval quality
    // benchmark.
    var out = new double[1536];
    for (String word : text.toLowerCase(Locale.ROOT).split("\\W+"))
      if (!word.isBlank()) out[Math.floorMod(word.hashCode(), 1536)] += 1;
    double norm = Math.sqrt(Arrays.stream(out).map(v -> v * v).sum());
    if (norm == 0) {
      out[0] = 1;
      norm = 1;
    }
    final double n = norm;
    return new Vector(
        Arrays.stream(out).map(v -> v / n).boxed().toList(),
        new Usage((long) text.length(), 0L, 0L, 0L, null, true));
  }
}
