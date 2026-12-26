package com.bandup.content.rag;

import com.bandup.content.client.ServiceHttp;
import com.bandup.content.persistence.ContentStore;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class RagEmbedding {
  private final ServiceHttp http;
  private final String ai, model;

  RagEmbedding(
      ServiceHttp http,
      @Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai,
      @Value("${OPENAI_EMBEDDING_MODEL:text-embedding-3-small}") String model) {
    this.http = http;
    this.ai = ai;
    this.model = model;
  }

  Map<String, Object> embed(UUID key, String text, String chunker) {
    return http.call(
        "POST",
        ai + "/internal/ai/embeddings",
        Map.of(
            "id",
            key,
            "text",
            text,
            "model",
            model,
            "chunkerVersion",
            chunker,
            "fingerprint",
            ContentStore.hash(ContentStore.hash(text) + ":" + chunker + ":" + model + ":1536")));
  }

  Map<String, Object> judge(UUID id, String query, String purpose, List<Map<String, Object>> hits) {
    return http.call(
        "POST",
        ai + "/internal/ai/rag-evaluations",
        Map.of(
            "id",
            id,
            "question",
            query,
            "purpose",
            purpose,
            "sources",
            hits.stream()
                .limit(3)
                .map(h ->
                    Map.of(
                        "chunkId",
                        h.get("chunkId"),
                        "documentVersionId",
                        h.get("documentVersionId"),
                        "text",
                        h.get("text")))
                .toList()));
  }

  RagService.Query query(
      String text, String track, String skill, String language, Map<String, Object> embedding) {
    if (!model.equals(embedding.get("model"))
        || !(embedding.get("dimension") instanceof Number n)
        || n.intValue() != 1536
        || !(embedding.get("vector") instanceof List<?> values))
      throw ContentStore.problem(
          422, "RAG_MODEL_MISMATCH", "Embedding result does not match the current configuration.");
    var vector = new ArrayList<Double>();
    for (Object value : values) {
      if (!(value instanceof Number number))
        throw ContentStore.problem(422, "RAG_VECTOR_INVALID", "Invalid vector.");
      vector.add(number.doubleValue());
    }
    RagService.vector(vector);
    return new RagService.Query(
        vector, model, track, skill, language, "ASSESSMENT", "INDEPENDENT", 5, text);
  }
}
