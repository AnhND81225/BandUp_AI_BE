package com.bandup.content.rag;

import java.math.*;
import java.util.*;

final class RagAnalytics {
  private RagAnalytics() {}

  static List<Map<String, Object>> rows(
      List<Map<String, Object>> outcomes, Map<String, Map<String, Object>> reviews) {
    var rows = new ArrayList<Map<String, Object>>();
    for (var o : outcomes) {
      for (String v : List.of("baseline", "hybrid")) {
        var row = new LinkedHashMap<String, Object>();
        for (String key :
            List.of(
                "caseId",
                "skillId",
                "category",
                "purpose",
                "mode",
                "metricVersion",
                "embeddingMs",
                "providerMode",
                "answerable",
                "rankingMs")) row.put(key, o.get(key));
        row.put("retrievalPairMs", o.get("endToEndMs"));
        row.put("variant", v);
        row.put("top10", o.getOrDefault(v + "Top10", o.get(v + "ChunkIds")));
        row.put("firstRank", o.get(v + "FirstRank"));
        row.put("searchMs", o.get(v + "Ms"));
        row.put("noContext", o.get(v + "NoContext"));
        for (String metric : List.of("Recall5", "Precision5", "MRR", "Ndcg10"))
          row.put(metric, Boolean.TRUE.equals(o.get("answerable")) ? o.get(v + metric) : null);
        row.put(
            "embeddingUsd",
            o.get("accounting") instanceof Map<?, ?> a ? a.get("estimatedCostUsd") : null);
        var review = reviews.get(o.get("caseId") + ":" + v);
        if (o.get(v + "Judge") instanceof Map<?, ?> judge) {
          for (String key :
              List.of(
                  "answerMs",
                  "judgeMs",
                  "answerUsd",
                  "judgeUsd",
                  "missing",
                  "claims",
                  "pairs",
                  "exactPairs",
                  "citationStatuses",
                  "supported",
                  "correct",
                  "provider",
                  "model",
                  "version")) row.put(key, judge.get(key));
          row.put("review", review == null ? "NOT_SAMPLED" : review.get("state"));
          row.put("machineFaithfulness", ratio(row.get("supported"), row.get("claims")));
          row.put("machineCitationAccuracy", ratio(row.get("correct"), row.get("pairs")));
          if (review != null && review.get("decision") instanceof Map<?, ?> decision) {
            row.put("supported", decision.get("supported"));
            row.put("correct", decision.get("correct"));
          }
          row.put("Faithfulness", ratio(row.get("supported"), row.get("claims")));
          row.put("CitationAccuracy", ratio(row.get("correct"), row.get("pairs")));
        }
        rows.add(row);
      }
    }
    return rows;
  }

  static Double ratio(Object hits, Object n) {
    return hits instanceof Number a && n instanceof Number b && b.intValue() > 0
        ? a.doubleValue() / b.doubleValue()
        : null;
  }

  static Map<String, Object> summary(List<Map<String, Object>> rows, String variant) {
    var selected = rows.stream().filter(r -> variant.equals(r.get("variant"))).toList();
    var m = new LinkedHashMap<String, Object>();
    m.put("variant", variant);
    m.put("cases", selected.size());
    m.put("pending", selected.stream().filter(r -> "PENDING".equals(r.get("review"))).count());
    m.put(
        "noContextCases",
        selected.stream().filter(r -> Boolean.FALSE.equals(r.get("answerable"))).count());
    m.put(
        "abstentionRecall",
        ratio(
            selected.stream()
                .filter(r ->
                    Boolean.FALSE.equals(r.get("answerable"))
                        && Boolean.TRUE.equals(r.get("noContext")))
                .count(),
            m.get("noContextCases")));
    for (String k :
        List.of(
            "Recall5",
            "Precision5",
            "MRR",
            "Ndcg10",
            "Faithfulness",
            "CitationAccuracy",
            "machineFaithfulness",
            "machineCitationAccuracy",
            "embeddingMs",
            "retrievalPairMs",
            "rankingMs",
            "searchMs",
            "answerMs",
            "judgeMs",
            "embeddingUsd",
            "answerUsd",
            "judgeUsd")) {
      var values =
          selected.stream()
              .map(r -> r.get(k))
              .filter(Number.class::isInstance)
              .map(x -> new BigDecimal(x.toString()))
              .sorted()
              .toList();
      int n = values.size();
      m.put(k + "Samples", n);
      var sum = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
      m.put(k, n == 0 ? null : sum.divide(BigDecimal.valueOf(n), 10, RoundingMode.HALF_UP));
      if (k.endsWith("Ms"))
        for (int p : List.of(50, 95, 99))
          m.put(k + "P" + p, n == 0 ? null : values.get((n * p - 1) / 100));
      if (k.endsWith("Usd")) m.put(k + "KnownTotal", n == 0 ? null : sum);
    }
    return m;
  }
}
