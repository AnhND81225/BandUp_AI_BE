package com.bandup.content.rag;

import com.bandup.content.persistence.ContentStore;
import com.bandup.content.security.ContentPermissions;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/admin/content/rag/reports/{id}")
public class RagReports {
  private static final String VIEW =
      "("
          + ContentPermissions.EDITORS
          + ") or hasAnyAuthority('PERM_AI_VIEWER','PERM_AI_OPERATOR','PERM_AI_BUDGET_MANAGER')";
  private final ContentStore store;
  private final ObjectMapper json;

  RagReports(ContentStore store, ObjectMapper json) {
    this.store = store;
    this.json = json;
  }

  private List<Map<String, Object>> data(UUID id, String skill, String purpose, boolean cases) {
    var report =
        store.one(
            "SELECT jsonb_build_object('version',version,'state',state,'model',model,'provider',provider_mode,'outcomes',outcomes,'metrics',metrics)::text FROM rag_report WHERE id=:id",
            Map.of("id", id));
    if (!Set.of("COMPLETED", "APPROVED", "REJECTED").contains(report.get("state")))
      throw ContentStore.problem(409, "RAG_REPORT_PENDING", "Wait for report completion.");
    var reviews = new HashMap<String, Map<String, Object>>();
    for (var r :
        store.rows(
            """
            SELECT jsonb_build_object('key',case_id::text||':'||variant,'decision',decision,
            'state',CASE WHEN decision IS NOT NULL THEN 'REVIEWED' WHEN sampled OR disputed THEN 'PENDING' ELSE 'NOT_SAMPLED' END)::text
            FROM rag_judgment WHERE report_id=:id
            """,
            Map.of("id", id))) reviews.put(r.get("key").toString(), r);
    List<Map<String, Object>> outcomes =
        json.readValue(
            store.json(report.get("outcomes")), new TypeReference<List<Map<String, Object>>>() {});
    if (skill.length() > 80 || purpose.length() > 32)
      throw ContentStore.problem(422, "VALIDATION_FAILED", "Invalid filters.");
    var filtered =
        outcomes.stream()
            .filter(o ->
                (skill.isEmpty() || skill.equals(o.get("skillId")))
                    && (purpose.isEmpty() || purpose.equals(o.get("purpose"))))
            .toList();
    if (filtered.isEmpty())
      throw ContentStore.problem(422, "VALIDATION_FAILED", "No matching results.");
    var rows = RagAnalytics.rows(filtered, reviews);
    var output =
        cases
            ? rows
            : List.of(RagAnalytics.summary(rows, "baseline"), RagAnalytics.summary(rows, "hybrid"));
    long reviewVersion = reviews.values().stream().filter(r -> r.get("decision") != null).count();
    for (var row : output) {
      row.put("reviewVersion", reviewVersion);
      row.put("reportId", id);
      row.put("reportVersion", report.get("version"));
      row.put("reportState", report.get("state"));
      row.put("embeddingProvider", report.get("provider"));
      row.put("embeddingModel", report.get("model"));
      row.put("schemaVersion", 1);
      if (!cases) {
        row.put("skillId", skill);
        row.put("purpose", purpose);
        var metrics = RagEvaluationWorker.metrics(filtered);
        row.put("linkedEmbeddingEstimatedCostUsd", metrics.get("linkedEmbeddingEstimatedCostUsd"));
        row.put("unknownCostCalls", metrics.get("unknownCostCalls"));
        row.remove("embeddingUsdKnownTotal");
        row.put(
            "comparable",
            report.get("metrics") instanceof Map<?, ?> m ? m.get("baselineComparable") : null);
      }
    }
    return output;
  }

  @GetMapping
  @PreAuthorize(VIEW)
  public List<Map<String, Object>> summary(
      @PathVariable UUID id,
      @RequestParam(defaultValue = "") String skill,
      @RequestParam(defaultValue = "") String purpose) {
    return data(id, skill, purpose, false);
  }

  @GetMapping("/results")
  @PreAuthorize(ContentPermissions.EDITORS)
  public List<Map<String, Object>> results(
      @PathVariable UUID id,
      @RequestParam(defaultValue = "") String skill,
      @RequestParam(defaultValue = "") String purpose) {
    return data(id, skill, purpose, true);
  }

  @GetMapping("/export")
  @PreAuthorize("(#scope == 'summary' and (" + VIEW + ")) or (" + ContentPermissions.EDITORS + ")")
  public ResponseEntity<byte[]> export(
      @PathVariable UUID id,
      @RequestParam String scope,
      @RequestParam String format,
      @RequestParam(defaultValue = "") String skill,
      @RequestParam(defaultValue = "") String purpose) {
    if (!Set.of("summary", "cases").contains(scope) || !Set.of("json", "csv").contains(format))
      throw ContentStore.problem(422, "VALIDATION_FAILED", "Unknown export format or scope.");
    var rows = data(id, skill, purpose, scope.equals("cases"));
    boolean csv = format.equals("csv");
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(
            "Content-Disposition",
            "attachment; filename=\"rag-" + scope + "-" + id + "." + format + "\"")
        .contentType(MediaType.parseMediaType(csv ? "text/csv;charset=UTF-8" : "application/json"))
        .body(
            csv
                ? csv(rows).getBytes(java.nio.charset.StandardCharsets.UTF_8)
                : json.writeValueAsBytes(rows));
  }

  static String csv(List<Map<String, Object>> rows) {
    var fields = new LinkedHashSet<String>();
    rows.forEach(r -> fields.addAll(r.keySet()));
    var text = new StringBuilder(String.join(",", fields)).append("\r\n");
    for (var row : rows)
      text.append(fields.stream().map(k -> cell(row.get(k))).collect(Collectors.joining(",")))
          .append("\r\n");
    return text.toString();
  }

  private static String cell(Object value) {
    String s = Objects.toString(value, "");
    if (value instanceof String && s.stripLeading().matches("(?s)^[=+@-].*")) s = "'" + s;
    return "\"" + s.replace("\"", "\"\"") + "\"";
  }
}
