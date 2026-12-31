package com.bandup.aitutor.job;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Private, per-request Coach context. Never used for retrieval or persisted as a new memory. */
final class CoachContext {
  private static final Pattern QUOTE =
      Pattern.compile("(?<![\\p{L}\\d])['‘“\"]([^\n\"”]{1,500}?)['’”\"](?![\\p{L}\\d])");
  private static final Pattern REQUEST =
      Pattern.compile(
          "(?U)\\b(?:in|using|bằng|sang)\\s+(english|vietnamese|tiếng anh|tiếng việt)\\b");
  private static final Pattern DRAFT =
      Pattern.compile(
          "(?U)\\b(?:original|my (?:draft|essay|sentence|writing)|bản nháp|bản gốc|bài viết của tôi|câu gốc|bài gốc)\\b");
  private static final Pattern SOURCE =
      Pattern.compile(
          "(?U)\\b(?:from (?:the|that) source|in (?:the|that) source|return to|quay lại|trong tài liệu)\\b");

  private static final Pattern WORD = Pattern.compile("\\p{L}+");
  private static final Pattern VI_MARK =
      Pattern.compile("[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]");

  private CoachContext() {}

  static String language(String question, String fallback) {
    String words = outside(question);
    var explicit = REQUEST.matcher(words);
    if (explicit.find())
      return Set.of("english", "tiếng anh").contains(explicit.group(1)) ? "en" : "vi";
    if (VI_MARK.matcher(words).find()) return "vi";
    return words.matches(
            "(?sU).*\\b(?:the|my|that|this|why|what|which|does|how|can|is|check|fix|explain|correct|give|show|compare|quote|replace|summarise|return|ignore|do|please)\\b.*")
        ? "en"
        : fallback;
  }

  static String outside(String q) {
    return Normalizer.normalize(QUOTE.matcher(q).replaceAll(" "), Normalizer.Form.NFC)
        .toLowerCase(Locale.ROOT);
  }

  private static String example(String q) {
    var matcher = QUOTE.matcher(q);
    if (!matcher.find()) return null;
    var value = matcher.group(1).strip();
    return matcher.find() || !value.contains(" ") ? null : value;
  }

  static void prepare(
      Map<String, Object> input, List<Map<String, Object>> history, List<Integer> verified) {
    String q = Objects.toString(input.get("question"), "");
    String words = outside(q);
    input.put("responseLanguage", language(q, input.get("defaultLanguage").toString()));
    String active = example(q);
    if (active == null && !DRAFT.matcher(words).find() && !SOURCE.matcher(words).find()) {
      if (CoachReferences.destination(input, words, history, verified)) return;
    }
    int start = active == null ? 0 : history.size();
    if (active == null && !SOURCE.matcher(words).find()) {
      for (int i : verified.reversed()) {
        String previous = history.get(i).get("text").toString();
        active = example(previous);
        if (active != null) {
          start = i;
          break;
        }
        if (SOURCE.matcher(outside(previous)).find() || DRAFT.matcher(outside(previous)).find())
          break;
      }
    }
    if (!verified.isEmpty() && verified.getLast() >= start) {
      String previous = history.get(verified.getLast()).get("text").toString();
      if (CoachReferences.restatement(words)
          || (verified.getLast() == history.size() - 2
              && words.strip().matches("(?U)(?:please )?use \\p{L}+ instead[.!?]?")))
        input.put("previousQuestion", previous);
      if (words.startsWith("replace ")
          && words.contains("example")
          && SOURCE.matcher(outside(previous)).find()) {
        input.remove("essay");
        start = verified.getLast();
      }
    }
    if (active != null) {
      if (DRAFT.matcher(words).find() && example(q) == null) CoachReferences.compare(input, active);
      input.put("activeExample", active);
      if (start < history.size()
          && words
              .strip()
              .matches(
                  "(?U)(?:(?:hãy )?viết lại (?:ví dụ|câu) (?:vừa rồi|vừa nãy|trước đó|trên) (?:bằng|sang) tiếng anh|(?:please )?rewrite (?:the |that )?(?:last |previous )?(?:example|sentence) in english)[.!?]?")) {
        input.put("rewriteOnly", true);
        int answer = verified.getLast() + 1;
        if (answer < history.size()) {
          String last = history.get(answer).get("text").toString();
          String original = active;
          // An explanation may quote the correction and individual words. Ignore
          // isolated words, and never choose between competing corrected phrases.
          var candidates =
              QUOTE
                  .matcher(last)
                  .results()
                  .map(m -> m.group(1).strip())
                  .filter(s ->
                      s.contains(" ") && !s.equalsIgnoreCase(original) && plainRewrite(original, s))
                  .distinct()
                  .toList();
          if (candidates.size() == 1) input.put("rewriteTarget", candidates.getFirst());
          else if (candidates.isEmpty()) {
            String first = last.lines().findFirst().orElse("");
            if (plainRewrite(active, first) && !first.equalsIgnoreCase(active))
              input.put("rewriteTarget", first);
          }
        }
      }
      if (!DRAFT.matcher(words).find()) input.remove("essay");
      if (words.matches("(?sU).*\\b(?:only (?:its |the )?verb|chỉ sửa động từ)\\b.*"))
        input.put("editScope", "VERB_ONLY");
    }
    if (input.containsKey("originalDraftPhrase") || input.containsKey("clarifyDraftReference"))
      start = history.size();
    if (!verified.isEmpty() && verified.getLast() >= start)
      input.put("focusIndex", verified.getLast() - start);
    if (input.containsKey("history")) input.put("history", history.subList(start, history.size()));
  }

  // A quoted English correction may be tagged EN even when the surrounding explanation is VI.
  // Reconcile only a strong Vietnamese signal outside quotes on a mixed-language example.
  static boolean validLanguage(
      String expected, String declared, String reply, Map<String, Object> input) {
    boolean matches = expected.equalsIgnoreCase(declared);
    if (!"vi".equals(expected)
        || !input.containsKey("activeExample")
        || input.containsKey("editScope")) return matches;
    String prose = outside(reply);
    var words = WORD.matcher(prose);
    int count = 0, marked = 0;
    while (words.find()) {
      count++;
      if (VI_MARK.matcher(words.group()).find()) marked++;
    }
    if (matches) {
      // Do not accept a long English explanation tagged VI solely because the example is English.
      return marked > 0 || count < 5 || !QUOTE.matcher(reply).find();
    }
    return "EN".equals(declared)
        && QUOTE
            .matcher(reply)
            .results()
            .anyMatch(q -> q.group(1).matches("[A-Za-z][A-Za-z ,.!?-]*"))
        && marked >= 3
        && marked * 4 >= count;
  }

  static boolean validRewrite(Map<String, Object> input, String reply) {
    if (!plainRewrite(input.get("activeExample").toString(), reply)) return false;
    if (!input.containsKey("rewriteTarget")) return true;
    return String.join(" ", tokens(reply))
        .equalsIgnoreCase(String.join(" ", tokens(input.get("rewriteTarget").toString())));
  }

  static boolean plainRewrite(String example, String reply) {
    String text = reply.strip();
    if (!text.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ,’'–-]*[.!?]?")) return false;
    String[] before = tokens(example), after = tokens(text);
    if (after.length > before.length + 2 || after.length < Math.max(1, before.length - 1))
      return false;
    // A quantifier example keeps its subject and wording across a correction.
    if (before.length >= 3 && before[0].matches("(?i)many|several|few|both")) {
      if (after.length < 3 || !after[0].equalsIgnoreCase(before[0])) return false;
      for (int i = 1; i < 3; i++) {
        if (!before[i].equalsIgnoreCase(after[i])
            && !(before[i] + "s").equalsIgnoreCase(after[i])
            && !(after[i] + "s").equalsIgnoreCase(before[i])) return false;
      }
    }
    return true;
  }

  static boolean limitedEdit(String example, String reply) {
    String[] before = tokens(example), after = tokens(reply);
    if (before.length != after.length || !before[0].equalsIgnoreCase(after[0])) return false;
    if (before.length >= 3
        && before[0].equalsIgnoreCase("many")
        && !before[1].equalsIgnoreCase(after[1])) return false;
    int differences = 0;
    for (int i = 0; i < before.length; i++) if (!before[i].equals(after[i])) differences++;
    return differences <= 1;
  }

  private static String[] tokens(String text) {
    return text.strip().replaceFirst("[.!?]$", "").split("\\s+");
  }
}
