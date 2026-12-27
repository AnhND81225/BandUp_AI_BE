package com.bandup.content.rag;

import java.util.*;

final class RagBench {
  private RagBench() {}

  static void rank(
      Map<String, Object> result, String prefix, Set<String> gold, List<Map<String, Object>> rows) {
    var ids = rows.stream().map(h -> h.get("chunkId").toString()).toList();
    result.put(prefix + "Top10", ids);
    if (gold.isEmpty()) return;
    Number first = rows.isEmpty() ? null : (Number) rows.getFirst().get("firstHit");
    if (first != null) result.put(prefix + "FirstRank", first);
    result.put(prefix + "MRR", first == null ? 0d : 1d / first.doubleValue());
    double dcg = 0, ideal = 0;
    int hits = 0;
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < 10; i++) {
      double discount = Math.log(2) / Math.log(2 + i);
      if (i < gold.size()) ideal += discount;
      if (i < ids.size() && gold.contains(ids.get(i)) && seen.add(ids.get(i))) {
        dcg += discount;
        if (i < 5) hits++;
      }
    }
    result.put(prefix + "Precision5", hits / 5d);
    result.put(prefix + "Ndcg10", dcg / ideal);
  }
}
