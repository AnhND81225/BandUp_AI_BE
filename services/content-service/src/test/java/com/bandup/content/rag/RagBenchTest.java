package com.bandup.content.rag;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class RagBenchTest {
  @Test
  void rankHandlesDepthAndMissingEvidence() {
    var result = new HashMap<String, Object>();
    var rows = new ArrayList<Map<String, Object>>();
    for (int i = 1; i <= 10; i++) rows.add(Map.of("chunkId", "" + i, "firstHit", 2));
    RagBench.rank(result, "a", Set.of("2", "7"), rows);
    assertEquals(.2, result.get("aPrecision5"));
    assertEquals(.5, result.get("aMRR"));
    assertEquals(
        (1 / Math.log(3) + 1 / Math.log(8)) / (1 / Math.log(2) + 1 / Math.log(3)),
        (Double) result.get("aNdcg10"),
        1e-9);
    RagBench.rank(result, "b", Set.of("11"), List.of(Map.of("chunkId", "0", "firstHit", 11)));
    assertEquals(1d / 11, result.get("bMRR"));
    assertEquals(0d, result.get("bNdcg10"));
    RagBench.rank(result, "c", Set.of(), List.of());
    assertFalse(result.containsKey("cMRR"));
    RagBench.rank(result, "d", Set.of("1"), List.of());
    assertEquals(0d, result.get("dMRR"));
  }

  @Test
  void partialCostsAndPercentiles() {
    var rows = new ArrayList<Map<String, Object>>();
    for (int i = 1; i <= 200; i++)
      rows.add(
          Map.of(
              "caseId",
              "c" + i,
              "baselineMs",
              i,
              "answerable",
              true,
              "accounting",
              i == 1 ? Map.of("estimatedCostUsd", 0.01) : Map.of()));
    var stats = RagAnalytics.summary(RagAnalytics.rows(rows, Map.of()), "baseline");
    assertEquals(190, ((Number) stats.get("searchMsP95")).intValue());
    assertEquals(198, ((Number) stats.get("searchMsP99")).intValue());
    assertEquals(1, stats.get("embeddingUsdSamples"));
    assertNull(stats.get("Faithfulness"));
    assertNull(stats.get("abstentionRecall"));
  }

  @Test
  void unsupportedCitationsAndMissingCitationsHaveDifferentDenominators() {
    var rows =
        RagAnalytics.rows(
            List.of(
                Map.of(
                    "caseId",
                    "one",
                    "hybridJudge",
                    Map.of(
                        "claims",
                        1,
                        "supported",
                        1,
                        "pairs",
                        1,
                        "correct",
                        0,
                        "exactPairs",
                        0,
                        "citationStatuses",
                        List.of("QUOTE_MISMATCH"),
                        "details",
                        List.of("private text"))),
                Map.of(
                    "caseId",
                    "two",
                    "hybridJudge",
                    Map.of("claims", 1, "supported", 1, "pairs", 0, "correct", 0, "missing", 1))),
            Map.of());
    var stats = RagAnalytics.summary(rows, "hybrid");
    assertEquals(1d, ((Number) stats.get("Faithfulness")).doubleValue());
    assertEquals(0d, ((Number) stats.get("CitationAccuracy")).doubleValue());
    assertEquals(1, stats.get("CitationAccuracySamples"));
    assertEquals(List.of("QUOTE_MISMATCH"), rows.get(1).get("citationStatuses"));
    assertFalse(rows.toString().contains("private text"));
    assertNull(rows.get(3).get("CitationAccuracy"));
  }
}
