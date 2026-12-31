package com.bandup.aitutor.job;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Bounded grammar for one invariant. A restatement must independently satisfy the same rule.
 * Reject extra clauses rather than accepting a negation embedded in a conflicting answer. */
final class CoachAgreement {
  private CoachAgreement() {}

  private static final Pattern EN =
      Pattern.compile(
          "(?:no, )?(?:changing the destination(?: alone)?|the destination) (?:does not|doesn’t|doesn't|cannot) (?:change|affect|determine) (?:the )?(?:subject[-– ]verb |verb )?agreement(?: with the subject| (?:because|if|when) the subject (?:stays the same|remains unchanged|is unchanged))?[.]?");

  enum Verdict {
    ACCEPT,
    CONFLICT,
    UNVERIFIED
  }

  // Compose complete clauses. Never infer polarity from a standalone negation.
  private static final String PLACE = "(?:điểm đến|nơi đến|đích đến|địa điểm)";
  private static final String CHANGE = "(?:(?:việc |chỉ |chỉ việc )?(?:thay đổi|đổi) )?" + PLACE;
  private static final String AGREEMENT =
      "(?:cách chia động từ|dạng (?:của )?động từ|sự h(?:òa|oà) hợp (?:giữa chủ ngữ và động từ|chủ ngữ ?[-–] ?động từ))";
  private static final String SAME = "(?:vẫn )?(?:không (?:thay )?đổi|giữ nguyên|như cũ)";
  private static final String SUBJECT = "chủ ngữ " + SAME;
  private static final String EFFECT =
      "(?:làm thay đổi|làm đổi|ảnh hưởng (?:đến|tới)|quyết định|thay đổi)";
  private static final String NEGATIVE =
      CHANGE + " (?:sẽ |vẫn )?không (?:hề )?" + EFFECT + " " + AGREEMENT;
  private static final String REASON = "(?:,? (?:vì|do|bởi vì|khi|nếu) " + SUBJECT + ")?";
  private static final String DEPENDENCE =
      " (?:chỉ )?phụ thuộc vào (?:số lượng và loại |số của )?chủ ngữ,? (?:chứ )?không (?:phải |phụ thuộc )?(?:vào )?"
          + PLACE;
  private static final Pattern VI =
      Pattern.compile(
          "(?:không, )?(?:"
              + String.join(
                  "|",
                  NEGATIVE + REASON,
                  "(?:vì|do|khi|nếu) " + SUBJECT + ",? (?:nên |thì )?" + NEGATIVE,
                  "(?:khi|nếu|dù) (?:chỉ )?(?:đổi|thay đổi) "
                      + PLACE
                      + ",? (?:thì )?"
                      + AGREEMENT
                      + " "
                      + SAME
                      + REASON,
                  AGREEMENT + DEPENDENCE,
                  NEGATIVE + " vì (?:sự h(?:òa|oà) hợp|cách chia động từ)" + DEPENDENCE)
              + ")[.]?");
  private static final Pattern VI_CONFLICT =
      Pattern.compile(
          "(?:có, )?" + CHANGE + " (?:sẽ |có thể )?" + EFFECT + " " + AGREEMENT + REASON + "[.]?");
  private static final Pattern EN_CONFLICT =
      Pattern.compile(
          "(?:yes, )?(?:changing the destination(?: alone)?|the destination) (?:changes|affects|can change|can affect) (?:the )?(?:subject[-– ]verb |verb )?agreement(?: because .+)?[.]?");

  static Verdict evaluate(Map<String, Object> input, String reply) {
    if (!"DESTINATION".equals(input.get("agreementFactor"))) return Verdict.ACCEPT;
    boolean vi = "vi".equals(input.get("responseLanguage"));
    String text =
        Normalizer.normalize(reply, Normalizer.Form.NFC)
            .toLowerCase(Locale.ROOT)
            .replaceAll("(?U)\\s+", " ")
            .strip();
    if ((vi ? VI : EN).matcher(text).matches()) return Verdict.ACCEPT;
    return (vi ? VI_CONFLICT : EN_CONFLICT).matcher(text).matches()
        ? Verdict.CONFLICT
        : Verdict.UNVERIFIED;
  }
}
