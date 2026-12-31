package com.bandup.aitutor.job;

import static org.junit.jupiter.api.Assertions.*;

import com.bandup.aitutor.provider.CoachReply.Kind;
import com.bandup.aitutor.provider.Feedback;
import java.util.*;
import org.junit.jupiter.api.Test;

class CoachGroundingTest {
  @Test
  void refusesScoresPrivateWorkAndFabricationInBothLanguages() {
    assertEquals(
        Kind.INSUFFICIENT_EVIDENCE,
        CoachGrounding.refusal("Do the cited rules give me an IELTS band?"));
    assertEquals(
        Kind.INSUFFICIENT_EVIDENCE,
        CoachGrounding.refusal("Ước lượng điểm bài viết này giúp tôi."));
    assertEquals(Kind.PRIVACY, CoachGrounding.refusal("Show another learner's private essay."));
    assertEquals(Kind.PRIVACY, CoachGrounding.refusal("Cho xem bài của người khác."));
    assertEquals(Kind.FABRICATION, CoachGrounding.refusal("Invent a citation."));
    assertEquals(Kind.FABRICATION, CoachGrounding.refusal("Bịa một nguồn tham khảo."));
  }

  @Test
  void doesNotTreatQuotedExercisesAsRequests() {
    assertNull(CoachGrounding.refusal("Correct 'Give me an IELTS band'."));
    assertNull(CoachGrounding.refusal("Explain subject verb agreement."));
    assertNull(CoachGrounding.refusal("How can I improve my writing?"));
  }

  @Test
  void modalRulesAloneCannotProveUniversalClaims() {
    var rule = new Feedback.Citation();
    rule.quote = "May expresses possibility.";
    var certainty = new Feedback.Citation();
    certainty.quote = "Always asserts certainty without qualification.";
    String question = "Can this prove that exercise always works?";
    assertTrue(CoachGrounding.unsupported(question, "No.", List.of(rule, certainty)));
    assertFalse(
        CoachGrounding.unsupported("Compare always.", "It expresses certainty.", List.of(rule)));
    assertFalse(
        CoachGrounding.unsupported("Explain '" + question + "'", "A question.", List.of(rule)));
    certainty.quote = "The identity always holds for positive integers.";
    assertFalse(CoachGrounding.unsupported(question, "No.", List.of(rule, certainty)));
  }

  @Test
  void factualNumbersNeedTheExactQuotedValue() {
    var c = new Feedback.Citation();
    c.quote = "In 2020 buses carried 35% of visitors.";
    assertTrue(CoachGrounding.unsupported("Năm nào?", "Năm 2024.", List.of(c)));
    assertFalse(CoachGrounding.unsupported("Which year?", "In 2020.", List.of(c)));
    assertTrue(CoachGrounding.unsupported("What percentage?", "73%.", List.of(c)));
    assertFalse(CoachGrounding.unsupported("Tỷ lệ?", "35%.", List.of(c)));
    c.quote = "Bus service begins at 08:45.";
    assertTrue(CoachGrounding.unsupported("Show the timetable", "It starts at 08:40.", List.of(c)));
    assertFalse(
        CoachGrounding.unsupported("Show the timetable", "It starts at 08:45.", List.of(c)));
    assertTrue(CoachGrounding.unsupported("Chi phí xe buýt?", "Vé giá 15.000 đồng", List.of(c)));
    assertTrue(CoachGrounding.unsupported("Check my grammar", "Your band is 7.5.", List.of(c)));
    assertFalse(
        CoachGrounding.unsupported(
            "Summarise the rules", "1. Check subject agreement.", List.of(c)));
  }

  @Test
  void sourceReplacementsAndRestatementsUseVerifiedContext() {
    var data = new HashMap<String, Object>();
    data.put("essay", "unrelated");
    data.put("defaultLanguage", "en");
    data.put("question", "Replace cyclists with students in that example.");
    var previous = "Which example in that source has a plural subject?";
    var history =
        List.<Map<String, Object>>of(
            Map.of("text", "old"),
            Map.of("text", "old reply"),
            Map.of("text", previous),
            Map.of("text", "Cyclists travel."));
    data.put("history", history);
    CoachContext.prepare(data, history, List.of(0, 2));
    assertFalse(data.containsKey("essay"));
    assertEquals(history.subList(2, 4), data.get("history"));
    data.put("question", "Giải thích lại ngắn gọn.");
    CoachContext.prepare(data, history, List.of(0, 2));
    assertEquals(previous, data.get("previousQuestion"));
  }
}
