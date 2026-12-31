package com.bandup.aitutor.job;

import static org.junit.jupiter.api.Assertions.*;

import com.bandup.aitutor.provider.CoachReply;
import com.bandup.aitutor.provider.ProviderFailure;
import java.util.*;
import org.junit.jupiter.api.Test;

class CoachSourcesTest {
  private final UUID chunk = UUID.randomUUID(),
      first = UUID.randomUUID(),
      second = UUID.randomUUID();

  private Map<String, Object> hit(UUID version) {
    return Map.of(
        "chunkId",
        chunk.toString(),
        "documentVersionId",
        version.toString(),
        "text",
        "Equipment is singular and takes was.",
        "sourceId",
        "untrusted");
  }

  private CoachReply.Citation ref(String id) {
    var c = new CoachReply.Citation();
    c.evidenceId = id;
    return c;
  }

  @Test
  void turn39ResolvesVerbatimTextIncludingSpacesAndCase() {
    var data = new HashMap<>(hit(first));
    data.put("text", "Countable cars take many or fewer.  Uncountable traffic takes much or less.");
    var sources = new CoachSources(List.of(data));
    assertEquals(
        List.of(
            new CoachSources.Span("S1-E1", "Countable cars take many or fewer."),
            new CoachSources.Span("S1-E2", "Uncountable traffic takes much or less.")),
        sources.project());
    assertEquals(
        "Countable cars take many or fewer.", sources.bind(List.of(ref("S1-E1"))).getFirst().quote);
    assertEquals(
        "Uncountable traffic takes much or less.",
        sources.bind(List.of(ref("S1-E2"))).getFirst().quote);
  }

  @Test
  void resolvedQuoteStillRequiresExactValidation() {
    var hits = List.of(hit(first));
    var citation = new CoachSources(hits).bind(List.of(ref("S1-E1"))).getFirst();
    citation.quote = "equipment is singular and takes was.";
    assertEquals(
        "COACH_CITATION_QUOTE_MISMATCH",
        assertThrows(
                ProviderFailure.class,
                () -> AiEngine.validateCitations(List.of(citation), hits, true))
            .code);
    citation.quote = " ";
    assertEquals(
        "COACH_CITATION_QUOTE_EMPTY",
        assertThrows(
                ProviderFailure.class,
                () -> AiEngine.validateCitations(List.of(citation), hits, true))
            .code);
  }

  @Test
  void turn43BindsOnlyCurrentVersionAndPreservesQuote() {
    var refs =
        new CoachSources(List.of(hit(first), hit(second)))
            .bind(List.of(ref("S2-E1"), ref("S1-E1")));
    assertEquals(chunk, refs.getFirst().chunkId);
    assertEquals(second, refs.getFirst().documentVersionId);
    assertEquals(first, refs.getLast().documentVersionId);
    assertEquals("Equipment is singular and takes was.", refs.getFirst().quote);
    assertEquals(
        second,
        new CoachSources(List.of(hit(second)))
            .bind(List.of(ref("S1-E1")))
            .getFirst()
            .documentVersionId);
  }

  @Test
  void rejectsStaleAndNonCanonicalAliasesWithoutFallback() {
    var sources = new CoachSources(List.of(hit(first)));
    for (String key :
        List.of(
            "S1",
            "S1-E2",
            "S2-E1",
            "S1-E0",
            "S01-E1",
            "s1-e1",
            " S1-E1",
            "S1-E1 ",
            "S1-E01",
            "S1-E999999999999999",
            chunk.toString())) {
      assertEquals(
          "COACH_EVIDENCE_ID_UNKNOWN",
          assertThrows(ProviderFailure.class, () -> sources.bind(List.of(ref("S1-E1"), ref(key))))
              .code);
    }
  }

  @Test
  void preservesUnicodeDecimalAndInternalWhitespaceWithinBoundedSpans() {
    String text = "Giá  1.25 USD.\nVí dụ: tên riêng! " + "A longer sentence. ".repeat(50) + "End.";
    var spans = new CoachSources(List.of(Map.of("text", text))).project();
    assertEquals(24, spans.size());
    assertEquals("Giá  1.25 USD.", spans.getFirst().text());
    assertTrue(spans.getLast().text().endsWith("End."));
    for (var span : spans) assertTrue(text.contains(span.text()));
  }

  @Test
  void malformedRetrievalCannotSupplyIds() {
    var bad = new HashMap<>(hit(first));
    bad.remove("documentVersionId");
    assertEquals(
        "COACH_CITATION_VERSION_MISMATCH",
        assertThrows(
                ProviderFailure.class,
                () -> new CoachSources(List.of(bad)).bind(List.of(ref("S1-E1"))))
            .code);
    bad.put("chunkId", "invalid");
    assertEquals(
        "COACH_CITATION_CHUNK_UNKNOWN",
        assertThrows(
                ProviderFailure.class,
                () -> new CoachSources(List.of(bad)).bind(List.of(ref("S1-E1"))))
            .code);
  }
}
