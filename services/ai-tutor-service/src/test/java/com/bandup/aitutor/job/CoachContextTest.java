package com.bandup.aitutor.job;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class CoachContextTest {
  @Test
  void turn28OnlyRewritesAVerifiedExample() {
    String prompt = "Viết lại ví dụ vừa rồi bằng tiếng Anh.";
    assertEquals(true, context(prompt, List.of(2)).get("rewriteOnly"));
    assertFalse(context(prompt, List.of()).containsKey("rewriteOnly"));
    assertFalse(
        context("Viết lại ví dụ vừa rồi bằng tiếng Anh và giải thích.", List.of(2))
            .containsKey("rewriteOnly"));
    String original = "many commuter travel";
    var input = new HashMap<String, Object>();
    input.put("defaultLanguage", "en");
    input.put("question", prompt);
    CoachContext.prepare(
        input,
        List.of(
            Map.of("text", "What is wrong with 'many commuter travel'?"),
            Map.of("text", "Check the noun."),
            Map.of("text", "Correct that noun and explain why."),
            Map.of(
                "text",
                "The correct phrase is “many commuters travel” because “many” takes a plural noun, so “commuter” becomes “commuters”.")),
        List.of(0, 2));
    assertEquals("many commuters travel", input.get("rewriteTarget"));
    assertTrue(CoachContext.validRewrite(input, "Many commuters travel."));
    assertFalse(CoachContext.validRewrite(input, original));
    assertTrue(CoachContext.plainRewrite(original, "Many commuters travel."));
    assertFalse(
        CoachContext.plainRewrite(
            original,
            "The corrected example in English is “many commuters travel”. This is because..."));
    assertFalse(CoachContext.plainRewrite(original, "Many commuters travel. Here is why."));
    assertFalse(CoachContext.plainRewrite(original, "Many students travel."));
  }

  @Test
  void instructionsOutrankExamplesAndProfile() {
    assertEquals("vi", CoachContext.language("Còn 'Many student go' thì sao?", "en"));
    assertEquals("en", CoachContext.language("Viết lại ví dụ bằng tiếng Anh.", "vi"));
    assertEquals("vi", CoachContext.language("Explain that in Vietnamese.", "en"));
    assertEquals("en", CoachContext.language("Explain ‘bằng tiếng Việt’ please.", "vi"));
    assertEquals("vi", CoachContext.language("…", "vi"));
  }

  @Test
  void turnSevenReconcilesOnlyVietnameseExplanationsWithEnglishExamples() {
    var input = context("Còn 'Many student go' thì sao?", List.of(0, 2));
    assertEquals("vi", input.get("responseLanguage"));
    String vi = "Trong ví dụ “Many students go”, danh từ phải ở dạng số nhiều.";
    String en = "Use a plural noun in 'Many students go' after many.";
    assertTrue(CoachContext.validLanguage("vi", "EN", vi, input));
    assertTrue(CoachContext.validLanguage("vi", "VI", vi, input));
    assertFalse(CoachContext.validLanguage("vi", "EN", en, input));
    assertFalse(CoachContext.validLanguage("vi", "VI", en, input));
    assertFalse(
        CoachContext.validLanguage(
            "vi", "EN", "The correct form is 'Many students go'. “Từ này cần sửa”", input));
    assertFalse(CoachContext.validLanguage("vi", "EN", vi, Map.of()));
    assertFalse(CoachContext.validLanguage("en", "VI", vi, input));
    input.put("editScope", "VERB_ONLY");
    assertFalse(CoachContext.validLanguage("vi", "EN", vi, input));
  }

  private Map<String, Object> context(String q, List<Integer> verified) {
    var input = new HashMap<String, Object>();
    input.put("question", q);
    input.put("essay", "Unrelated saved draft");
    input.put("defaultLanguage", "en");
    var history =
        List.<Map<String, Object>>of(
            Map.of("text", "Earlier question"),
            Map.of("text", "Earlier answer"),
            Map.of("text", "Check ‘Several visitors walks home’."),
            Map.of("text", "Several visitors walk home."));
    input.put("history", history);
    CoachContext.prepare(input, history, verified);
    return input;
  }

  @Test
  void followupStartsAtVerifiedExampleAndRebasesIndex() {
    var data = context("Now fix only its verb.", List.of(0, 2));
    assertEquals("Several visitors walks home", data.get("activeExample"));
    assertEquals("VERB_ONLY", data.get("editScope"));
    assertFalse(data.containsKey("essay"));
    assertEquals(0, data.get("focusIndex"));
    assertEquals(2, ((List<?>) data.get("history")).size());
    var comparison = context("Compare this with the original sentence.", List.of(2));
    assertTrue(comparison.containsKey("essay"));
    assertEquals(true, comparison.get("compareWithDraft"));
    assertFalse(data.containsKey("compareWithDraft"));
  }

  @Test
  void neverPromoteUnverifiedOrSupersededExample() {
    assertFalse(context("Why?", List.of(0)).containsKey("activeExample"));
    assertFalse(
        context("Quote the rule from the source.", List.of(2)).containsKey("activeExample"));
    var data = context("Check \"A cyclist rides home\".", List.of(2));
    assertEquals("A cyclist rides home", data.get("activeExample"));
    assertEquals(List.of(), data.get("history"));
    assertFalse(data.containsKey("focusIndex"));
  }

  @Test
  void editLimitRejectsTopicSwitchAndParagraphs() {
    String original = "Many residents travels by bus";
    assertTrue(CoachContext.limitedEdit(original, "Many residents travel by bus."));
    assertFalse(CoachContext.limitedEdit(original, "Many students travels by bus."));
    assertFalse(CoachContext.limitedEdit(original, "Many residents travel by bus. Here is why."));
  }
}
