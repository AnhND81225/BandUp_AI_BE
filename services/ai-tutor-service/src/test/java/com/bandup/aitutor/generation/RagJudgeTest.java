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
}
