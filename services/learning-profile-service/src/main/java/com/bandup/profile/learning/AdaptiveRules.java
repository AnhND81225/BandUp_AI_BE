package com.bandup.profile.learning;

import java.time.*;
import java.util.*;
import tools.jackson.databind.JsonNode;

/** Deterministic product policy. Objective accuracy is not an IELTS score. */
final class AdaptiveRules {
  record Policy(
      String id, int recurring, int resolve, int mastery, int dates, int hours, double accuracy) {}

  record Trial(
      UUID evaluation,
      UUID attempt,
      String hash,
      String skill,
      String pattern,
      String comparison,
      Instant at,
      Instant expires,
      LocalDate studyDate,
      boolean independent,
      boolean correct,
      int total,
      int correctCount) {}

  static String skill(JsonNode finding) {
    return "AGREEMENT".equals(finding.path("category").asString())
        ? "grammar.agreement"
        : finding.path("skillId").asString();
  }

  static String pattern(JsonNode finding) {
    String value =
        finding
            .path("patternKey")
            .asString(finding.path("category").asString())
            .toLowerCase(Locale.ROOT);
    if (value.matches("[a-z0-9_.-]{1,80}") && !value.equals("unclassified")) return value;
    if (finding.hasNonNull("patternKey")
        || !Set.of("writing.task1", "writing.task2").contains(finding.path("skillId").asString("")))
      return "unclassified";
    // AI categories can be prose. Only use a known rubric criterion as a fallback.
    return switch (finding.path("criterion").asString("")) {
      case "TASK_RESPONSE" -> "task_response";
      case "TASK_ACHIEVEMENT" -> "task_achievement";
      case "COHERENCE_COHESION" -> "coherence_cohesion";
      case "LEXICAL_RESOURCE" -> "lexical_resource";
      case "GRAMMATICAL_RANGE_ACCURACY" -> "grammatical_range_accuracy";
      default -> "unclassified";
    };
  }

  static List<Trial> trials(List<JsonNode> evidence) {
    var out = new ArrayList<Trial>();
    for (var e : evidence) {
      if (!e.path("measurement").asString().equals("REVIEWED_OBJECTIVE")) continue;
      var c = e.path("context");
      // Passage results are practice feedback until separate Reading calibration.
      if (Set.of("READING", "LISTENING").contains(c.path("contentType").asString(""))) continue;
      var groups = new TreeMap<String, List<JsonNode>>();
      e.path("feedback")
          .path("coverage")
          .forEach(q -> {
            if (q.path("reviewed").asBoolean())
              groups
                  .computeIfAbsent(
                      q.path("skillId").asString() + ":" + q.path("patternKey").asString(),
                      k -> new ArrayList<>())
                  .add(q);
          });
      for (var group : groups.values()) {
        int answered = (int) group.stream().filter(v -> v.path("answered").asBoolean()).count();
        if (answered == 0) continue;
        int correct = (int) group.stream().filter(q -> q.path("correct").asBoolean()).count();
        var q = group.getFirst();
        out.add(
            new Trial(
                UUID.fromString(e.path("id").asString()),
                UUID.fromString(e.path("attempt_id").asString()),
                c.path("contentHash").asString(),
                q.path("skillId").asString(),
                q.path("patternKey").asString(),
                c.path("track").asString()
                    + "|"
                    + c.path("difficulty").asString()
                    + "|exact-choice-v1",
                Instant.parse(c.path("submittedAt").asString()),
                Instant.parse(c.path("submittedAt").asString())
                    .plus(
                        Duration.ofDays(
                            group.stream()
                                .mapToInt(v -> v.path("reviewAfterDays").asInt())
                                .min()
                                .orElse(0))),
                c.path("studyDate").asString("").isBlank()
                    ? null
                    : LocalDate.parse(c.path("studyDate").asString()),
                c.path("mode").asString().equals("INDEPENDENT") && !c.path("assisted").asBoolean(),
                correct == group.size(),
                answered,
                correct));
      }
    }
    return out;
  }

  static List<Trial> fresh(List<Trial> trials, Instant after, Set<String> excluded) {
    // One observation per content fingerprint: replay, reattempt and equivalent revision cannot
    // inflate evidence.
    var byHash = new TreeMap<String, Trial>();
    for (var t : trials)
      if (t.independent()
          && !t.hash().isBlank()
          && t.at().isAfter(after)
          && !excluded.contains(t.hash()))
        byHash.merge(t.hash(), t, (a, b) -> a.at().isAfter(b.at()) ? a : b);
    return new ArrayList<>(byHash.values());
  }

  static boolean spaced(List<Trial> trials, ZoneId zone, Policy p) {
    if (trials.isEmpty()) return false;
    var min = trials.stream().map(Trial::at).min(Comparator.naturalOrder()).orElseThrow();
    var max = trials.stream().map(Trial::at).max(Comparator.naturalOrder()).orElseThrow();
    return trials.stream()
                .map(t -> t.studyDate() == null ? t.at().atZone(zone).toLocalDate() : t.studyDate())
                .distinct()
                .count()
            >= p.dates()
        && !Duration.between(min, max).minusHours(p.hours()).isNegative();
  }

  static Map<String, Object> skillState(
      List<Trial> all,
      ZoneId zone,
      Policy p,
      boolean unresolvedCritical,
      boolean historicallyMastered) {
    var attempts = new TreeMap<String, List<Trial>>();
    for (var t : all)
      attempts.computeIfAbsent(t.attempt().toString(), k -> new ArrayList<>()).add(t);
    var combined = new ArrayList<Trial>();
    for (var group : attempts.values()) {
      var t = group.getFirst();
      combined.add(
          new Trial(
              t.evaluation(),
              t.attempt(),
              t.hash(),
              t.skill(),
              "*",
              t.comparison(),
              t.at(),
              group.stream().map(Trial::expires).min(Comparator.naturalOrder()).orElse(t.expires()),
              t.studyDate(),
              t.independent(),
              group.stream().allMatch(Trial::correct),
              group.stream().mapToInt(Trial::total).sum(),
              group.stream().mapToInt(Trial::correctCount).sum()));
    }
    var trials = fresh(combined, Instant.EPOCH, Set.of());
    int total = trials.stream().mapToInt(Trial::total).sum(),
        correct = trials.stream().mapToInt(Trial::correctCount).sum();
    Double accuracy = total == 0 ? null : (double) correct / total;
    var successes = trials.stream().filter(Trial::correct).toList();
    var latest = trials.stream().max(Comparator.comparing(Trial::at));
    boolean fresh = latest.map(t -> t.expires().isAfter(Instant.now())).orElse(false);
    boolean meets =
        fresh
            && successes.size() >= p.mastery()
            && spaced(successes, zone, p)
            && accuracy != null
            && accuracy >= p.accuracy()
            && !unresolvedCritical
            && latest.map(Trial::correct).orElse(false);
    String state =
        total == 0
            ? "UNASSESSED"
            : meets
                ? "MASTERED"
                : (!fresh || historicallyMastered)
                    ? "REVIEW_DUE"
                    : successes.size() >= 2 ? "DEVELOPING" : "LEARNING";
    var out = new LinkedHashMap<String, Object>();
    out.put("state", state);
    out.put("accuracy", accuracy);
    out.put("evidenceCount", trials.size());
    out.put("correctOpportunities", correct);
    out.put("totalOpportunities", total);
    out.put("policyVersion", p.id());
    out.put("estimatedBand", null);
    out.put(
        "reasonCode",
        meets
            ? "INDEPENDENT_GATE_MET"
            : total == 0
                ? "NO_VERIFIED_INDEPENDENT_EVIDENCE"
                : unresolvedCritical
                    ? "UNRESOLVED_CRITICAL_PATTERN"
                    : "MASTERY_EVIDENCE_INSUFFICIENT");
    out.put("freshUntil", latest.map(t -> t.expires().toString()).orElse(null));
    out.put("freshness", fresh ? "CURRENT" : "REVIEW_DUE");
    out.put("lastAssessedAt", latest.map(t -> t.at().toString()).orElse(null));
    return out;
  }

  private AdaptiveRules() {}
}
