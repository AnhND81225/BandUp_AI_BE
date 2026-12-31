package com.bandup.aitutor.job;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class CoachReferencesTest {
  @Test
  void literalSourceExampleOnlyForUnambiguousCurrentEvidence() {
    String example = "For example, many commuters travel by bus.";
    Map<String, Object> hit = Map.of("sourceId", "S1", "text", "One simple rule. " + example);
    var input = new HashMap<String, Object>();
    input.put("question", "Which example in that source has a plural subject?");
    input.put("essay", "Draft.");
    CoachReferences.sourceExample(input, List.of(hit, hit), new CoachSources(List.of(hit, hit)));
    assertFalse(input.containsKey("sourceExampleEvidenceId"));
    var ambiguous = new HashMap<>(hit);
    ambiguous.put("text", example + " For example, people walk.");
    CoachReferences.sourceExample(input, List.of(ambiguous), new CoachSources(List.of(ambiguous)));
    assertFalse(input.containsKey("sourceExampleEvidenceId"));
    input.put("question", "Compare my draft with the example in the source.");
    CoachReferences.sourceExample(input, List.of(hit), new CoachSources(List.of(hit)));
    assertEquals("Draft.", input.get("essay"));
    assertFalse(input.containsKey("sourceExampleEvidenceId"));
    input.put("question", "Ví dụ trong nguồn là gì?");
    CoachReferences.sourceExample(input, List.of(hit), new CoachSources(List.of(hit)));
    assertEquals("S1-E2", input.get("sourceExampleEvidenceId"));
    assertFalse(input.containsKey("essay"));
  }

  private static final String DESTINATION = "Does changing the destination change the agreement?";
  private static final String COMPARISON = "How does this relate to the original sentence?";
  private static final List<Map<String, Object>> TURNS =
      List.of(
          Map.of("text", "Replace commuters with students in that example."),
          Map.of("text", "Many students travel by bus."),
          Map.of("text", DESTINATION),
          Map.of("text", "An answer that should not be repeated."));

  private Map<String, Object> resolve(
      String question, String draft, List<Map<String, Object>> history, List<Integer> verified) {
    var input = new HashMap<String, Object>();
    input.put("question", question);
    input.put("defaultLanguage", "en");
    input.put("essay", draft);
    input.put("history", history);
    CoachContext.prepare(input, history, verified);
    return input;
  }

  @Test
  void newFactorSupersedesLastReplacementAndRejectsDrift() {
    var prior = TURNS.subList(0, 2);
    var input = resolve(DESTINATION, "draft", prior, List.of(0));
    assertEquals("DESTINATION", input.get("agreementFactor"));
    assertEquals(List.of(), input.get("history"));
    assertFalse(input.containsKey("essay"));
    assertFalse(input.containsKey("focusIndex"));
    assertFalse(CoachReferences.aligned(input, "The new noun is plural."));
    assertTrue(
        CoachReferences.aligned(input, "Changing the destination does not change agreement."));
    assertTrue(
        CoachReferences.repeatsSubstitution(
            prior,
            List.of(0),
            "Changing the destination (for example, from “commuters” to “students”) does not change agreement."));
    assertFalse(CoachReferences.repeatsSubstitution(prior, List.of(), "commuters and students"));
  }

  @Test
  void vietnameseRestatementUsesVerifiedQuestionAndNoPreviousAnswer() {
    String q = "Giải thích lại bằng một câu ngắn.";
    var input = resolve(q, "draft", TURNS, List.of(0, 2));
    assertEquals("vi", input.get("responseLanguage"));
    assertEquals(DESTINATION, input.get("previousQuestion"));
    assertEquals("DESTINATION", input.get("agreementFactor"));
    assertEquals(List.of(), input.get("history"));
    assertTrue(
        CoachReferences.aligned(input, "Đổi điểm đến không làm thay đổi cách chia động từ."));
    assertFalse(CoachReferences.aligned(input, "Chủ ngữ là số nhiều."));
    assertFalse(resolve(q, "draft", TURNS, List.of(0)).containsKey("agreementFactor"));
    assertFalse(
        resolve("Explain again about the noun.", "draft", TURNS, List.of(2))
            .containsKey("agreementFactor"));
    assertFalse(
        resolve("Check 'destination agreement'.", "draft", TURNS, List.of(2))
            .containsKey("agreementFactor"));
  }

  private Map<String, Object> compare(String draft) {
    return resolve(
        COMPARISON,
        draft,
        List.of(
            Map.of("text", "Check 'Many residents travels by bus'."),
            Map.of("text", "Many residents travel by bus."),
            Map.of("text", "Now fix only its verb."),
            Map.of("text", "Many residents travel by bus.")),
        List.of(0, 2));
  }

  @Test
  void draftAndLaterExampleHaveDistinctRolesEvenAfterVerbOnlyTurn() {
    var input = compare("Many student goes to university by bus. Better routes help residents.");
    assertEquals("Many student goes", input.get("originalDraftPhrase"));
    assertEquals("Many residents travels", input.get("currentExamplePhrase"));
    assertFalse(input.containsKey("essay"));
    assertFalse(input.containsKey("editScope"));
    assertFalse(input.containsKey("focusIndex"));
    assertEquals(List.of(), input.get("history"));
    assertFalse(
        CoachReferences.aligned(input, "The original “Many residents travels” needs a base verb."));
    assertTrue(
        CoachReferences.aligned(
            input, "Compare “Many student goes” and “many residents travels”."));
  }

  @Test
  void ambiguousDraftDoesNotPromoteFirstMatch() {
    var input = compare("Many student goes home. Many teachers walk.");
    assertEquals(true, input.get("clarifyDraftReference"));
    assertFalse(input.containsKey("originalDraftPhrase"));
    assertFalse(input.containsKey("essay"));
    assertFalse(input.containsKey("compareWithDraft"));
    assertEquals(List.of(), input.get("history"));
    assertFalse(compare("Unrelated prose.").containsKey("originalDraftPhrase"));
  }

  @Test
  void parallelExampleWorksBeyondTransportFixture() {
    var input =
        resolve(
            "So sánh với câu gốc.",
            "Several writers enjoys reading.",
            List.of(
                Map.of("text", "Check 'Several authors likes history'."), Map.of("text", "Prior")),
            List.of(0));
    assertEquals("Several writers enjoys", input.get("originalDraftPhrase"));
    assertEquals("Several authors likes", input.get("currentExamplePhrase"));
  }

  @Test
  void restatementDoesNotCrossRefusalsOrSourceSwitches() {
    var history = new ArrayList<>(TURNS);
    history.add(Map.of("text", "Giải thích lại bằng tiếng Việt."));
    history.add(Map.of("text", "Answer"));
    String q = "Nói lại bằng cách khác.";
    assertEquals(DESTINATION, resolve(q, "draft", history, List.of(2, 4)).get("previousQuestion"));
    assertFalse(resolve(q, "draft", history, List.of(2)).containsKey("agreementFactor"));
    assertFalse(resolve(q, "draft", history, List.of(4)).containsKey("agreementFactor"));
    history.set(4, Map.of("text", "Explain again using source B."));
    assertFalse(resolve(q, "draft", history, List.of(2, 4)).containsKey("agreementFactor"));
  }
}
