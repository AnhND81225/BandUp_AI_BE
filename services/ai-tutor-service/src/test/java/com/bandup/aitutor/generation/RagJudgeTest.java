package com.bandup.aitutor.generation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class RagJudgeTest {
  @Test
  void citationMustMatchAndSupportClaim() {
    var source =
        new RagJudge.Evidence(UUID.randomUUID(), UUID.randomUUID(), "The door opens at nine.");
    var answer = new RagJudge.Answer();
    var claim = new RagJudge.Claim();
    claim.statement = "Opens at nine";
    claim.quote = "nine";
    claim.source = 1;
    answer.claims = List.of(claim);
    var v = new RagJudge.Verdict();
    v.claim = 1;
    v.grounded = true;
    v.citedSourceSupports = false;
    var d = new RagJudge.Decision();
    d.verdicts = List.of(v);
    assertEquals(0, RagJudge.score(List.of(source), answer, d).get("correct"));
    v.citedSourceSupports = true;
    assertEquals(1, RagJudge.score(List.of(source), answer, d).get("correct"));
    claim.source = 5;
    assertEquals(true, RagJudge.score(List.of(source), answer, d).get("disputed"));
    claim.source = 0;
    assertEquals(0, RagJudge.score(List.of(source), answer, d).get("pairs"));
    v.claim = 2;
    assertThrows(RuntimeException.class, () -> RagJudge.score(List.of(source), answer, d));
  }

  private static final String RULE = "Many requires a plural count noun.";
  private static final String VERB =
      "In the present simple, plural subjects take the base form of the verb.";
  private final List<RagJudge.Evidence> sources =
      List.of(
          new RagJudge.Evidence(UUID.randomUUID(), UUID.randomUUID(), RULE),
          new RagJudge.Evidence(UUID.randomUUID(), UUID.randomUUID(), VERB));

  private RagJudge.Claim claim(int source, String quote) {
    var c = new RagJudge.Claim();
    c.statement = "Use students after many";
    c.source = source;
    c.quote = quote;
    return c;
  }

  private RagJudge.Verdict verdict(int index, boolean grounded, boolean cited) {
    var v = new RagJudge.Verdict();
    v.claim = index;
    v.grounded = grounded;
    v.citedSourceSupports = cited;
    return v;
  }

  private Map<String, Object> evaluate(List<RagJudge.Claim> claims, RagJudge.Verdict... verdicts) {
    var a = new RagJudge.Answer();
    a.claims = claims;
    var d = new RagJudge.Decision();
    d.verdicts = List.of(verdicts);
    return RagJudge.score(sources, a, d);
  }

  @Test
  void bothStagesUseTheSameQuestionAndExplicitSourceNumbers() {
    var request =
        new RagJudge.Request(UUID.randomUUID(), "Correct Many student goes", "COACH", sources);
    var answer = new RagJudge.Answer();
    answer.claims = List.of(claim(1, RULE));
    var first = RagJudge.promptData(request, null);
    var second = RagJudge.promptData(request, answer);
    assertEquals(request.question(), second.get("question"));
    assertEquals(
        List.of(new RagJudge.NumberedSource(1, RULE), new RagJudge.NumberedSource(2, VERB)),
        second.get("sources"));
    assertEquals(answer.claims, second.remove("claims"));
    assertEquals(first, second);
    assertEquals(Set.of("purpose", "question", "sources"), first.keySet());
  }

  @Test
  void groundedCorrectionDoesNotMakeAnInventedQuoteCorrect() {
    for (var c :
        List.of(
            claim(1, "Many students go to university by bus."),
            claim(2, RULE),
            claim(1, "Many requires a plural noun."),
            claim(1, RULE.toLowerCase(Locale.ROOT)))) {
      var r = evaluate(List.of(c), verdict(1, true, true));
      assertEquals(1, r.get("supported"));
      assertEquals(1, r.get("pairs"));
      assertEquals(0, r.get("correct"));
      assertEquals(List.of("QUOTE_MISMATCH"), r.get("citationStatuses"));
      assertEquals(true, r.get("disputed"));
    }
    var good = evaluate(List.of(claim(1, RULE)), verdict(1, true, true));
    assertEquals(1, good.get("correct"));
    assertEquals(false, good.get("disputed"));
  }

  @Test
  void reasonsFollowClaimOrderEvenWhenJudgeReordersVerdicts() {
    var result =
        evaluate(
            List.of(
                claim(0, ""),
                claim(-1, RULE),
                claim(2, " "),
                claim(1, RULE),
                claim(2, VERB),
                claim(1, RULE)),
            verdict(6, true, true),
            verdict(5, true, false),
            verdict(4, false, true),
            verdict(3, true, true),
            verdict(2, true, true),
            verdict(1, true, true));
    assertEquals(
        List.of(
            "MISSING_SOURCE",
            "INVALID_SOURCE",
            "EMPTY_QUOTE",
            "UNGROUNDED",
            "UNSUPPORTED_QUOTE",
            "SUPPORTED"),
        result.get("citationStatuses"));
    assertEquals(1, result.get("missing"));
    assertEquals(5, result.get("pairs"));
    assertEquals(3, result.get("exactPairs"));
    assertEquals(1, result.get("correct"));
  }

  @Test
  void malformedOutputCannotSilentlyBecomeAZeroScore() {
    var c = claim(1, RULE);
    var v = verdict(1, true, true);
    assertThrows(RuntimeException.class, () -> evaluate(List.of(c, c), v, v));
    v.citedSourceSupports = null;
    assertThrows(RuntimeException.class, () -> evaluate(List.of(c), v));
    c.source = null;
    assertThrows(RuntimeException.class, () -> evaluate(List.of(c), verdict(1, true, true)));
  }
}
