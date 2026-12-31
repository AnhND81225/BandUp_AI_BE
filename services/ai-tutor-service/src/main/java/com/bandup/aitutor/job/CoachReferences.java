package com.bandup.aitutor.job;

import java.util.*;
import java.util.regex.Pattern;

/** Per-call reference resolution. Only the current draft and verified user questions qualify. */
final class CoachReferences {
  private static final Pattern DESTINATION =
      Pattern.compile("(?U)\\b(?:destinations?|điểm đến|nơi đến|đích đến|địa điểm)\\b");
  private static final Pattern AGREEMENT =
      Pattern.compile("(?U)\\b(?:agreement|subject.?verb|hòa hợp|hoà hợp|chia động từ)\\b");
  private static final Pattern RESTATE =
      Pattern.compile(
          "(?U)^(?:please |hãy )?(?:giải thích lại|nói lại|explain (?:that |it )?again|restate|say that again)\\b");
  // Only resolve short, parallel quantifier phrases when the draft has one distinct match.
  private static final Pattern OPENING =
      Pattern.compile("(?iuU)\\b(many|several|both|few)\\s+\\p{L}+\\s+\\p{L}+\\b");

  private static final Pattern SUBSTITUTION =
      Pattern.compile("(?U)^(?:replace|thay) (\\p{L}{2,40}) (?:with|bằng) (\\p{L}{2,40})\\b");

  private CoachReferences() {}

  private static final Pattern SOURCE_EXAMPLE =
      Pattern.compile(
          "(?iuU)(?:^|(?<=[.!?])\\s+)((?:for example|for instance|ví dụ)[,:]\\s+[^.!?\\r\\n]{1,215}[.!?])");

  // Offer a copyable example only when unambiguous. The reply still goes through
  // exact hit, quote and Content verification. Never fix a returned quote.
  static void sourceExample(
      Map<String, Object> input, List<Map<String, Object>> hits, CoachSources sources) {
    String q = CoachContext.outside(Objects.toString(input.get("question"), ""));
    if (hits.size() != 1
        || input.containsKey("activeExample")
        || input.containsKey("agreementFactor")
        || !q.matches("(?sU).*\\b(?:example|ví dụ)\\b.*")
        || !q.matches(
            "(?sU).*\\b(?:in|from|trong|từ) (?:the |that |this )?(?:source|passage|nguồn|tài liệu)\\b.*")
        || q.matches("(?sU).*\\b(?:my|draft|essay|replace|compare|thay|so sánh|bản nháp)\\b.*"))
      return;
    var hit = hits.getFirst();
    var match = SOURCE_EXAMPLE.matcher(hit.get("text").toString());
    if (!match.find()) return;
    String quote = match.group(1);
    if (match.find()) return;
    var example = sources.project().stream().filter(s -> s.text().equals(quote)).findFirst();
    if (example.isEmpty()) return;
    input.put("sourceExampleEvidenceId", example.get().evidenceId());
    input.remove("essay");
  }

  // Check only the previous edit, without sending its competing nouns to the model.
  static boolean repeatsSubstitution(
      List<Map<String, Object>> history, List<Integer> verified, String reply) {
    String text = normalize(reply);
    for (int i : verified.reversed()) {
      String question = CoachContext.outside(history.get(i).get("text").toString());
      if (DESTINATION.matcher(question).find()) continue;
      var edit = SUBSTITUTION.matcher(normalize(question));
      return edit.find() && contains(text, edit.group(1)) && contains(text, edit.group(2));
    }
    return false;
  }

  private static boolean contains(String text, String phrase) {
    return Pattern.compile("(?U)\\b" + Pattern.quote(phrase) + "\\b").matcher(text).find();
  }

  static boolean restatement(String words) {
    return RESTATE.matcher(words.strip()).find();
  }

  private static boolean sameTopic(String words) {
    return restatement(words)
        && !AGREEMENT.matcher(words).find()
        && !DESTINATION.matcher(words).find()
        && !words.contains(" about ")
        && !words.contains(" về ");
  }

  static boolean destination(
      Map<String, Object> input,
      String words,
      List<Map<String, Object>> history,
      List<Integer> verified) {
    String previous = null;
    String topic = words;
    int next = history.size() - 2;
    // Only contiguous verified pairs in the existing bounded history qualify.
    for (int i : verified.reversed()) {
      if (!sameTopic(topic) || i != next) break;
      previous = history.get(i).get("text").toString();
      topic = CoachContext.outside(previous);
      if (!topic.equals(previous.toLowerCase(Locale.ROOT))
          || topic.contains("my draft")
          || topic.contains("source")
          || topic.contains("bản nháp")
          || topic.contains("nguồn")) return false;
      next -= 2;
    }
    if (!DESTINATION.matcher(topic).find() || !AGREEMENT.matcher(topic).find()) return false;
    input.put("agreementFactor", "DESTINATION");
    if (previous != null) input.put("previousQuestion", previous);
    // A previous noun replacement is not evidence about a destination change.
    input.remove("essay");
    if (input.containsKey("history")) input.put("history", List.of());
    return true;
  }

  static void compare(Map<String, Object> input, String active) {
    input.put("compareWithDraft", true);
    String words = CoachContext.outside(input.get("question").toString());
    if (!words.matches(
        "(?sU).*\\b(?:original|compare|relate|bản gốc|câu gốc|so sánh|liên hệ)\\b.*")) return;
    var current = OPENING.matcher(active);
    if (!current.lookingAt()) return;
    String determiner = current.group(1);
    String opening = current.group();
    if (current.find()) return;
    var match = OPENING.matcher(Objects.toString(input.get("essay"), ""));
    String original = null;
    while (match.find()) {
      if (!match.group(1).equalsIgnoreCase(determiner)) continue;
      if (original != null) {
        input.remove("compareWithDraft");
        input.remove("essay");
        input.put("clarifyDraftReference", true);
        return;
      }
      original = match.group();
    }
    if (original == null || normalize(original).equals(normalize(opening))) return;
    input.put("originalDraftPhrase", original);
    input.put("currentExamplePhrase", opening);
    input.remove("essay");
  }

  private static String normalize(String value) {
    return java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFC)
        .toLowerCase(Locale.ROOT)
        .replaceAll("(?U)\\s+", " ")
        .strip();
  }

  static boolean aligned(Map<String, Object> input, String reply) {
    String text = normalize(reply);
    if ("DESTINATION".equals(input.get("agreementFactor"))) {
      return DESTINATION.matcher(text).find()
          && !text.matches(
              "(?sU).*\\b(?:changing|replacing|switching) (?:the )?(?:subject|noun) (?:from|with)\\b.*");
    }
    if (!input.containsKey("originalDraftPhrase")) return true;
    for (String key : List.of("originalDraftPhrase", "currentExamplePhrase")) {
      String phrase = normalize(input.get(key).toString());
      if (!contains(text, phrase)) return false;
    }
    return true;
  }
}
