package com.bandup.aitutor.job;

import com.bandup.aitutor.provider.CoachReply;
import com.bandup.aitutor.provider.Feedback;
import com.bandup.aitutor.provider.ProviderFailure;
import java.util.*;
import java.util.regex.Pattern;

/** One immutable evidence selection per request, after applying the context budget. */
final class CoachSources {
  record Span(String evidenceId, String text) {}

  private record Binding(Map<String, Object> hit, String quote) {}

  private static final Pattern BREAK = Pattern.compile("(?U)(?<=[.!?])\\s+");
  private static final Pattern WORD = Pattern.compile("(?U)\\S+");
  private static final int MAX_PER_HIT = 24;
  private final Map<String, Binding> bindings = new LinkedHashMap<>();

  CoachSources(List<Map<String, Object>> hits) {
    for (int i = 0; i < hits.size(); i++) {
      var hit = hits.get(i);
      String text = hit.get("text").toString().strip();
      int start = 0, number = 1;
      var boundaries = BREAK.matcher(text);
      while (number < MAX_PER_HIT && boundaries.find()) {
        String part = text.substring(start, boundaries.start());
        if (!enoughWords(part)) continue;
        if (!enoughWords(text.substring(boundaries.end()))) break;
        add(i, number++, hit, part);
        start = boundaries.end();
      }
      add(i, number, hit, text.substring(start));
    }
  }

  private static boolean enoughWords(String value) {
    var words = WORD.matcher(value);
    return words.find() && words.find() && words.find();
  }

  private void add(int index, int number, Map<String, Object> hit, String quote) {
    bindings.put("S" + (index + 1) + "-E" + number, new Binding(hit, quote));
  }

  List<Span> project() {
    return bindings.entrySet().stream()
        .map(e -> new Span(e.getKey(), e.getValue().quote()))
        .toList();
  }

  List<Feedback.Citation> bind(List<CoachReply.Citation> proposed) {
    var bound = new ArrayList<Feedback.Citation>();
    for (var ref : proposed) {
      if (ref == null) throw new ProviderFailure("COACH_CITATION_NULL", null);
      if (ref.evidenceId == null || ref.evidenceId.isBlank())
        throw new ProviderFailure("COACH_EVIDENCE_ID_MISSING", null);
      var binding = bindings.get(ref.evidenceId);
      if (binding == null) throw new ProviderFailure("COACH_EVIDENCE_ID_UNKNOWN", null);
      var hit = binding.hit();
      var citation = new Feedback.Citation();
      citation.chunkId = identifier(hit.get("chunkId"), "COACH_CITATION_CHUNK_UNKNOWN");
      citation.documentVersionId =
          identifier(hit.get("documentVersionId"), "COACH_CITATION_VERSION_MISMATCH");
      citation.quote = binding.quote();
      bound.add(citation);
    }
    return bound;
  }

  private static UUID identifier(Object value, String code) {
    try {
      return UUID.fromString(Objects.toString(value, ""));
    } catch (IllegalArgumentException invalid) {
      throw new ProviderFailure(code, null);
    }
  }
}
