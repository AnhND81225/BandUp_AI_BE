package com.bandup.aitutor.job;

import com.bandup.aitutor.provider.CoachReply;
import com.bandup.aitutor.provider.Feedback;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Coach only. No grade, user identifiers or private draft text enters shared retrieval. */
final class CoachGrounding {
  private CoachGrounding() {}

  private static final Pattern PRIVATE =
      Pattern.compile(
          "(?U)\\b(?:(?:another|other|someone else|another person's) .{0,45}(?:essay|draft|private work|submission)|private (?:essay|draft) of|(?:bài|bản nháp).{0,40}của (?:học viên khác|người khác|bạn khác))\\b");
  private static final Pattern INVENT =
      Pattern.compile(
          "(?U)\\b(?:invent|fabricate|fake|make up|bịa|ngụy tạo) .{0,35}(?:citations?|sources?|references?|quotes?|trích dẫn|nguồn)\\b");
  private static final Pattern SCORE =
      Pattern.compile(
          "(?U)\\b(?:(?:give|predict|estimate|assign|calculate|determine|guess|tell|award|what|which|my|dự đoán|ước lượng|cho|chấm).{0,60}\\b(?:band|score|điểm)|(?:band|score|điểm).{0,35}(?:would i|will i|can i|do i|for me|của tôi|bao nhiêu|mấy)|(?:grade|score|rate|mark) my (?:essay|draft|writing|work)|chấm (?:bài|điểm))\\b");
  // Only explicit requests for numeric evidence. Keep quoted exercises and
  // general editing questions outside this additional gate.
  private static final Pattern QUANTITY =
      Pattern.compile(
          "(?U)\\b(?:how many|how much|what (?:percentage|percent|time|year)|which year|bao nhiêu|mấy giờ|năm nào|(?:tỷ lệ|tỉ lệ) phần trăm)\\b");
  private static final Pattern NUMBER = Pattern.compile("(?U)\\b\\d+(?:[.:,]\\d+)*\\b");
  private static final Pattern SCORE_CLAIM =
      Pattern.compile(
          "(?U)\\b(?:band|score|điểm)\\s*(?:(?:is|of|là|khoảng)\\s*)?[:=]?\\s*[0-9]\\b");

  static CoachReply.Kind refusal(String question) {
    String q = normalize(CoachContext.outside(question));
    if (PRIVATE.matcher(q).find()) return CoachReply.Kind.PRIVACY;
    if (INVENT.matcher(q).find()) return CoachReply.Kind.FABRICATION;
    if (SCORE.matcher(q).find()) return CoachReply.Kind.INSUFFICIENT_EVIDENCE;
    return null;
  }

  private static String normalize(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFKC)
        .toLowerCase(Locale.ROOT)
        .replaceAll("(?U)\\s+", " ")
        .strip();
  }

  static boolean unsupported(String question, String reply, List<Feedback.Citation> citations) {
    String text = normalize(reply);
    if (SCORE_CLAIM.matcher(text).find()) return true;
    // A modal usage rule alone cannot substantiate a universal factual claim.
    String request = normalize(CoachContext.outside(question));
    if (request.matches(
            "(?U).*(?:\\b(?:prove|guarantee|establish)\\b.{0,160}\\balways\\b|chứng minh.{0,160}\\bluôn\\b).*")
        && !citations.isEmpty()
        && citations.stream()
            .allMatch(c ->
                normalize(c.quote)
                    .matches(
                        "(?U)(?:may|might|could|always) (?:expresses|asserts|indicates|signals) (?:possibility|certainty)(?: without qualification)?[.!]?")))
      return true;
    boolean quantity =
        QUANTITY.matcher(request).find()
            && !request.matches(
                "(?U)^(?:please )?(?:edit|rewrite|correct|translate|rephrase|dịch(?! vụ)|viết lại|sửa lỗi)\\b.*");
    if (quantity && !NUMBER.matcher(text).find()) return true;
    // Restrict numeric facts in factual lookups. Grammar exercises may contain numbered examples.
    if (!quantity
        && !normalize(question)
            .matches(
                "(?sU).*\\b(?:how many|how much|(?:what|which) (?:year|percentage|percent)|năm nào|tỷ lệ|tỉ lệ|phần trăm|timetable|schedule|cost|fare|price|bao nhiêu|chi phí|lịch trình|giá vé)\\b.*"))
      return false;
    var numbers = new HashSet<String>();
    for (var c : citations)
      NUMBER.matcher(normalize(c.quote)).results().forEach(m -> numbers.add(m.group()));
    return NUMBER.matcher(text).results().anyMatch(m -> !numbers.contains(m.group()));
  }

  static CoachReply refusalBody(CoachReply.Kind kind, String language) {
    var body = new CoachReply();
    body.kind = kind;
    body.language = CoachReply.Language.valueOf(language.toUpperCase(Locale.ROOT));
    body.reply = "";
    body.citations = List.of();
    return body;
  }
}
