package com.bandup.content.rag;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bandup.content.client.ServiceHttp;
import com.bandup.content.knowledge.KnowledgeDrafts;
import com.bandup.content.knowledge.KnowledgeGeneration;
import com.bandup.content.persistence.ContentStore;
import com.bandup.content.web.ImportRequestLimit;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    properties = {
      "bandup.security.issuer=https://identity.example",
      "bandup.security.jwk-set-uri=https://identity.example/jwks",
      "bandup.ingest.enabled=false",
      "bandup.generation.enabled=false",
      "bandup.rag-judge.enabled=true",
      "bandup.rag-evaluation.enabled=false"
    })
@AutoConfigureMockMvc
@Testcontainers
class AdvancedRagIntegrationTest {
  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer(
              org.testcontainers.utility.DockerImageName.parse(
                      new org.testcontainers.images.builder.ImageFromDockerfile(
                              "bandup/postgres-vector:test-m5", false)
                          .withDockerfile(
                              java.nio.file.Path.of("../../infra/postgres-vector/Dockerfile"))
                          .get())
                  .asCompatibleSubstituteFor("postgres"))
          .withInitScript("vector-init.sql");

  @Autowired MockMvc mvc;
  @Autowired JdbcClient db;
  @Autowired ObjectMapper json;
  @Autowired IndexWorker indexWorker;
  @Autowired KnowledgeGeneration generation;
  @Autowired RagEvaluationWorker evaluationWorker;
  @Autowired RagSearch search;
  @MockitoBean ServiceHttp http;

  record Document(UUID source, UUID doc, UUID version, UUID chunk, UUID index) {}

  List<Double> vector = new ArrayList<>(Collections.nCopies(1536, 0.0));

  @BeforeEach
  void isolate() {
    db.sql("TRUNCATE source,rag_case,rag_quality_gate CASCADE").update();
    db.sql("UPDATE rag_control SET active_policy='exact-v1',version=0").update();
    vector.set(0, 1.0);
    when(http.call(eq("POST"), contains("/internal/ai/embeddings"), any()))
        .thenAnswer(inv -> {
          var body = json.valueToTree(inv.getArgument(2));
          return Map.of(
              "vector",
              vector,
              "model",
              "text-embedding-3-small",
              "dimension",
              1536,
              "callId",
              UUID.nameUUIDFromBytes(body.path("text").asString().getBytes(StandardCharsets.UTF_8)),
              "providerMode",
              "SIMULATED",
              "accounting",
              Map.of("estimatedCostUsd", 0, "usageQuality", "SIMULATED"));
        });
  }

  RequestPostProcessor actor(String name, String... roles) {
    return jwt()
        .jwt(j ->
            j.subject(name)
                .claim("azp", "ai-tutor-worker")
                .claim(
                    "resource_access",
                    Map.of(
                        "bandup-content",
                        Map.of(
                            "roles",
                            Arrays.stream(roles)
                                .filter(r -> r.startsWith("PERM_"))
                                .map(r -> r.substring(5))
                                .toList()))))
        .authorities(
            Arrays.stream(roles)
                .map(SimpleGrantedAuthority::new)
                .toArray(SimpleGrantedAuthority[]::new));
  }

  RequestPostProcessor author() {
    return actor("author", "ROLE_CONTENT_AUTHOR", "PERM_KNOWLEDGE_AUTHOR");
  }

  RequestPostProcessor reviewer() {
    return actor("reviewer", "ROLE_CONTENT_REVIEWER", "PERM_KNOWLEDGE_REVIEWER");
  }

  RequestPostProcessor publisher() {
    return actor("publisher", "PERM_KNOWLEDGE_PUBLISHER");
  }

  RequestPostProcessor learner() {
    return actor("learner", "ROLE_LEARNER");
  }

  Map<String, Object> post(String path, Object input, RequestPostProcessor who, int status)
      throws Exception {
    return post(path, input, who, status, UUID.randomUUID());
  }

  Map<String, Object> post(
      String path, Object input, RequestPostProcessor who, int status, UUID key) throws Exception {
    var response =
        mvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                    .with(who)
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(input)))
            .andExpect(status().is(status))
            .andReturn()
            .getResponse();
    return json.readValue(
        response.getContentAsString(),
        new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  // Disposable SQL fixtures stand for reviewed data solely to exercise engineering invariants.
  // They are never exported as human corpus review, provider calibration or release-quality
  // evidence.
  Document document(String text, String skill, String track, String rights, UUID chunk) {
    UUID source = UUID.randomUUID(),
        doc = UUID.randomUUID(),
        version = UUID.randomUUID(),
        index = UUID.randomUUID();
    db.sql(
            "INSERT INTO source(id,uri,title,author,rights_status,license,terms,allowed_uses,permission_ref,attribution,checked_at,reviewer_id,created_by) VALUES(:id,'urn:bandup:synthetic','Synthetic source','test',:rights,'test-only','test-only','[\"DISPLAY\",\"TEACH\",\"EMBED\",\"GENERATE\"]','test-only','Synthetic fixture; no production review',now(),'reviewer','author')")
        .param("id", source)
        .param("rights", rights)
        .update();
    db.sql("INSERT INTO knowledge_document(id,source_id) VALUES(:id,:source)")
        .param("id", doc)
        .param("source", source)
        .update();
    db.sql(
            "INSERT INTO knowledge_document_version(id,document_id,revision,skill_id,track,language,title,objective,markdown,content_hash,state,author_id,reviewer_id) VALUES(:id,:doc,1,:skill,:track,'en','Synthetic concept','Test evidence',:text,:hash,'PUBLISHED','author','reviewer')")
        .param("id", version)
        .param("doc", doc)
        .param("skill", skill)
        .param("track", track)
        .param("text", text)
        .param("hash", ContentStore.hash(text))
        .update();
    db.sql(
            "INSERT INTO knowledge_chunk(id,version_id,ordinal,section,text,start_offset,end_offset,text_hash) VALUES(:id,:version,0,'Concept',:text,0,:end,:hash)")
        .param("id", chunk)
        .param("version", version)
        .param("text", text)
        .param("end", text.length())
        .param("hash", ContentStore.hash(text))
        .update();
    db.sql(
            "INSERT INTO index_revision(id,version_id,model,dimension,chunker_version,state,activated_at) VALUES(:id,:version,'text-embedding-3-small',1536,'curated-v1','ACTIVE',now())")
        .param("id", index)
        .param("version", version)
        .update();
    db.sql(
            "INSERT INTO chunk_embedding(chunk_id,index_revision_id,fingerprint,embedding,call_id) VALUES(:chunk,:index,:hash,CAST(:vector AS vector),:call)")
        .param("chunk", chunk)
        .param("index", index)
        .param("hash", ContentStore.hash(text))
        .param("vector", vector.toString())
        .param("call", UUID.randomUUID())
        .update();
    db.sql("UPDATE knowledge_document SET active_index_id=:index WHERE id=:id")
        .param("index", index)
        .param("id", doc)
        .update();
    return new Document(source, doc, version, chunk, index);
  }

  KnowledgeDrafts.Metadata metadata(Document d) {
    return new KnowledgeDrafts.Metadata(
        d.source(),
        "grammar.agreement",
        "Academic",
        "en",
        "Imported concept",
        "Explain the rule",
        "reviewer");
  }

  Map<String, Object> command(long version) {
    return Map.of("expectedVersion", version, "reason", "Synthetic engineering verification");
  }

  String base = "/api/v1/admin/content";

  @Test
  void releaseRequiresAnswerableAndNoContextEvidence() {
    var mapper = new tools.jackson.databind.ObjectMapper();
    var cases = mapper.createArrayNode();
    cases.addObject().put("answerable", true);
    assertFalse(RagEvaluation.hasBothCohorts(cases, 1));
    cases.addObject().put("answerable", false);
    assertTrue(RagEvaluation.hasBothCohorts(cases, 2));
    assertFalse(RagEvaluation.hasBothCohorts(cases, 3));
    cases.addObject();
    assertFalse(RagEvaluation.hasBothCohorts(cases, 3));
  }

  @Test
  void hybridFusesKeywordsAfterRightsTrackSkillAndLanguageFilters() throws Exception {
    for (int i = 1; i <= 8; i++)
      document(
          "General distractor " + i, "grammar.agreement", "Academic", "VERIFIED", new UUID(0, i));
    var relevant =
        document(
            "Quokka plural agreement: plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            new UUID(0, 100));
    var revoked =
        document(
            "Quokka hidden revoked passage",
            "grammar.agreement",
            "Academic",
            "REVOKED",
            new UUID(0, 101));
    document(
        "Quokka wrong track",
        "grammar.agreement",
        "General Training",
        "VERIFIED",
        new UUID(0, 102));
    document("Quokka wrong skill", "grammar.articles", "Academic", "VERIFIED", new UUID(0, 103));
    var query =
        new RagService.Query(
            vector,
            "text-embedding-3-small",
            "Academic",
            "grammar.agreement",
            "en",
            "ASSESSMENT",
            "INDEPENDENT",
            5,
            "quokka");
    assertFalse(
        search.search(query, "exact-v1", null).stream()
            .anyMatch(h -> h.get("chunkId").equals(relevant.chunk().toString())));
    var hits = search.search(query, "hybrid-rrf-v1", null);
    assertEquals(relevant.chunk().toString(), hits.getFirst().get("chunkId"));
    assertTrue(hits.stream().noneMatch(h -> h.get("chunkId").equals(revoked.chunk().toString())));
    var wrong =
        new RagService.Query(
            vector,
            "text-embedding-3-small",
            "General Training",
            "grammar.tense",
            "vi",
            "ASSESSMENT",
            "INDEPENDENT",
            5,
            "quokka");
    assertTrue(search.search(wrong, "hybrid-rrf-v1", null).isEmpty());
    mvc.perform(get("/api/v1/content/knowledge/" + revoked.doc()).with(learner()))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/content/knowledge").param("query", "quokka").with(learner()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(2));
  }

  @Test
  void importDeduplicatesImmutableDraftAndChecksRightsBeforeParsing() throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    String text = "# Rule\n\n😀 Plural subjects take plural verbs.\n\n## Example\n\nStudents go.";
    var input =
        new KnowledgeDrafts.Import(
            metadata(d),
            "md",
            Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
    var first = post(base + "/knowledge/imports", input, author(), 200);
    var second = post(base + "/knowledge/imports", input, author(), 200);
    assertEquals(first.get("versionId"), second.get("versionId"));
    assertEquals(true, second.get("duplicate"));
    String version = first.get("versionId").toString();
    assertEquals(
        "DRAFT",
        db.sql("SELECT state FROM knowledge_document_version WHERE id=:id")
            .param("id", UUID.fromString(version))
            .query(String.class)
            .single());
    var chunks =
        db.sql("SELECT text,start_offset,end_offset FROM knowledge_chunk WHERE version_id=:id")
            .param("id", UUID.fromString(version))
            .query((r, n) ->
                text.substring(r.getInt("start_offset"), r.getInt("end_offset"))
                    .equals(r.getString("text")))
            .list();
    assertTrue(chunks.stream().allMatch(Boolean::booleanValue));
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () ->
            db.sql("UPDATE knowledge_document_version SET markdown='changed' WHERE id=:id")
                .param("id", UUID.fromString(version))
                .update());
    db.sql("UPDATE source SET rights_status='REVOKED' WHERE id=:id")
        .param("id", d.source())
        .update();
    assertEquals(
        "CONTENT_RIGHTS_NOT_VERIFIED",
        post(
                base + "/knowledge/imports",
                new KnowledgeDrafts.Import(metadata(d), "pdf", "invalid"),
                author(),
                422)
            .get("code"));
    mvc.perform(get("/api/v1/content/knowledge/" + d.doc()).with(learner()))
        .andExpect(status().isNotFound());
  }

  @Test
  void shadowBuildPreservesActivePointerAndCannotActivateWithoutRealReviewedGate()
      throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    UUID key = UUID.randomUUID();
    String path =
        base + "/knowledge/documents/" + d.doc() + "/versions/" + d.version() + "/reindex";
    var build = post(path, command(0), publisher(), 202, key);
    assertEquals(build, post(path, command(0), publisher(), 202, key));
    UUID index = UUID.fromString(build.get("id").toString());
    assertTrue(indexWorker.runOne());
    assertTrue(indexWorker.runOne());
    assertEquals(
        "READY",
        db.sql("SELECT state FROM index_revision WHERE id=:id")
            .param("id", index)
            .query(String.class)
            .single());
    assertEquals(
        d.index(),
        db.sql("SELECT active_index_id FROM knowledge_document WHERE id=:id")
            .param("id", d.doc())
            .query(UUID.class)
            .single());
    assertEquals(
        "RAG_QUALITY_GATE_BLOCKED",
        post(base + "/rag/indexes/" + index + "/activate", command(1), publisher(), 409)
            .get("code"));
    assertEquals(
        "RAG_QUALITY_GATE_BLOCKED",
        post(base + "/rag/policies/hybrid-rrf-v1/activate", command(0), publisher(), 409)
            .get("code"));
    db.sql("UPDATE index_revision SET state='REVOKED' WHERE id=:id")
        .param("id", d.index())
        .update();
    assertEquals(
        "CONTENT_STATE_CONFLICT",
        post(base + "/rag/indexes/" + d.index() + "/rollback", command(0), publisher(), 409)
            .get("code"));
  }

  @Test
  void revocationDuringEmbeddingPreventsVectorCommitAndJobCompletion() throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    var build =
        post(
            base + "/knowledge/documents/" + d.doc() + "/versions/" + d.version() + "/reindex",
            command(0),
            publisher(),
            202);
    doAnswer(
            inv -> {
              db.sql("UPDATE source SET rights_status='REVOKED' WHERE id=:id")
                  .param("id", d.source())
                  .update();
              return Map.of(
                  "vector",
                  vector,
                  "model",
                  "text-embedding-3-small",
                  "dimension",
                  1536,
                  "callId",
                  UUID.randomUUID());
            })
        .when(http)
        .call(eq("POST"), contains("/internal/ai/embeddings"), any());
    indexWorker.runOne();
    assertEquals(
        0L,
        db.sql("SELECT count(*) FROM chunk_embedding WHERE index_revision_id=:id")
            .param("id", UUID.fromString(build.get("id").toString()))
            .query(Long.class)
            .single());
    assertEquals(
        "FAILED",
        db.sql("SELECT state FROM ingestion_job WHERE id=:id")
            .param("id", UUID.fromString(build.get("jobId").toString()))
            .query(String.class)
            .single());
  }

  @Test
  void reviewedEvaluationReportsMeasuredResultsButSimulatedRunCannotPromote() throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    var c =
        post(
            base + "/rag/cases",
            new RagEvaluation.Case(
                "plural subjects",
                "Academic",
                "grammar.agreement",
                "en",
                "ANSWERABLE",
                List.of(d.chunk()),
                "reviewer",
                null),
            author(),
            201);
    String caseId = c.get("id").toString();
    assertEquals(
        "ACCESS_DENIED",
        post(
                base + "/rag/cases/" + caseId + "/review",
                new RagEvaluation.Review(0L, true, "Synthetic reviewer fixture", null, null),
                actor("author", "ROLE_CONTENT_REVIEWER", "PERM_KNOWLEDGE_REVIEWER"),
                403)
            .get("code"));
    post(
        base + "/rag/cases/" + caseId + "/review",
        new RagEvaluation.Review(0L, true, "Synthetic engineering label only", null, null),
        reviewer(),
        200);
    var run =
        post(
            base + "/rag/reports",
            new RagEvaluation.Run(List.of(UUID.fromString(caseId)), "reviewer", null),
            publisher(),
            202);
    assertTrue(evaluationWorker.runOne());
    UUID reportId = UUID.fromString(run.get("id").toString());
    var report =
        db.sql("SELECT metrics::text FROM rag_report WHERE id=:id")
            .param("id", reportId)
            .query(String.class)
            .single();
    String reportPath = base + "/rag/reports/" + reportId;
    var metricsViewer = actor("viewer", "PERM_AI_VIEWER");
    mvc.perform(get(reportPath).with(metricsViewer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].Precision5").value(0.2));
    mvc.perform(get(reportPath + "/export?scope=summary&format=csv").with(metricsViewer))
        .andExpect(status().isOk());
    mvc.perform(get(reportPath + "/export?scope=cases&format=json").with(metricsViewer))
        .andExpect(status().isForbidden());
    mvc.perform(get(reportPath + "/export?scope=cases&format=json").with(publisher()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].caseId").value(caseId))
        .andExpect(jsonPath("$[0].query_text").doesNotExist());
    mvc.perform(get(reportPath + "/results").with(learner())).andExpect(status().isForbidden());
    var metrics = json.readTree(report);
    assertEquals(1, metrics.path("sampleSize").asInt());
    assertEquals(1, metrics.path("answerableCases").asInt());
    assertEquals(0, metrics.path("noContextCases").asInt());
    assertEquals(1.0, metrics.path("hybridRecall5").asDouble());
    assertTrue(metrics.path("hybridP95Ms").asLong() >= 0);
    assertEquals(
        "SIMULATED",
        db.sql("SELECT provider_mode FROM rag_report WHERE id=:id")
            .param("id", reportId)
            .query(String.class)
            .single());
    assertEquals(
        "COMPLETED",
        db.sql("SELECT state FROM rag_report WHERE id=:id")
            .param("id", reportId)
            .query(String.class)
            .single());
    long version =
        db.sql("SELECT version FROM rag_report WHERE id=:id")
            .param("id", reportId)
            .query(Long.class)
            .single();
    UUID judgment = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO rag_judgment(id,report_id,case_id,variant,result,sampled,disputed)
            VALUES(:id,:report,:cid,'hybrid','{"claims":1,"pairs":1,"exactPairs":0}',true,false)
            """)
        .param("id", judgment)
        .param("report", reportId)
        .param("cid", UUID.fromString(caseId))
        .update();
    mvc.perform(get(reportPath + "/reviews").with(reviewer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].caseId").value(caseId));
    mvc.perform(get(reportPath + "/reviews").with(actor("other", "PERM_KNOWLEDGE_REVIEWER")))
        .andExpect(status().isForbidden());
    post(
        reportPath + "/review",
        new RagEvaluation.Review(version, true, "Pending", 1.0, 1.0),
        reviewer(),
        409);
    String decisionPath = reportPath + "/results/" + judgment + "/review";
    post(decisionPath, new RagReviews.Decision(0L, "Impossible", 0, 1), reviewer(), 422);
    post(decisionPath, new RagReviews.Decision(0L, "Non-verbatim quote", 1, 1), reviewer(), 422);
    var decision = new RagReviews.Decision(0L, "Evidence checked", 1, 0);
    post(decisionPath, decision, reviewer(), 200);
    post(decisionPath, decision, reviewer(), 409);
    mvc.perform(get(reportPath).with(metricsViewer))
        .andExpect(jsonPath("$[0].reviewVersion").value(1));
    post(
        base + "/rag/reports/" + reportId + "/review",
        new RagEvaluation.Review(
            version, true, "Test-only independent fixture; not real quality evidence", 1.0, 1.0),
        reviewer(),
        200);
    var gate =
        post(
            base + "/rag/gates",
            new RagEvaluation.Thresholds(
                0.9, 0.95, 1.0, 0.9, 500, "publisher-reviewer", "urn:test:policy-only"),
            publisher(),
            201);
    post(
        base + "/rag/gates/" + gate.get("id") + "/review",
        new RagEvaluation.Review(0L, true, "Test-only policy fixture", null, null),
        actor("publisher-reviewer", "PERM_KNOWLEDGE_PUBLISHER"),
        200);
    assertEquals(
        "RAG_QUALITY_GATE_BLOCKED",
        post(
                base + "/rag/policies/hybrid-rrf-v1/activate",
                new RagOperations.Switch(
                    0L,
                    "Test simulated gate",
                    reportId,
                    UUID.fromString(gate.get("id").toString())),
                publisher(),
                409)
            .get("code"));
    assertEquals(
        "exact-v1", db.sql("SELECT active_policy FROM rag_control").query(String.class).single());
  }

  @Test
  void changedCorpusInvalidatesReviewedLabelsAndPrivateDebuggerPayloadIsNotRetained()
      throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    String query = "synthetic unique debug marker";
    UUID key = UUID.randomUUID();
    var preview =
        new RagOperations.Preview(
            true, query, "Academic", "grammar.agreement", "en", "hybrid-rrf-v1", null);
    post(base + "/rag/preview", preview, publisher(), 200, key);
    assertEquals(
        0L,
        db.sql("SELECT count(*) FROM content_command WHERE result::text LIKE :query")
            .param("query", "%" + query + "%")
            .query(Long.class)
            .single());
    assertEquals(
        0L,
        db.sql("SELECT count(*) FROM content_audit WHERE reason LIKE :query")
            .param("query", "%" + query + "%")
            .query(Long.class)
            .single());
    db.sql("UPDATE source SET rights_status='REVOKED' WHERE id=:id")
        .param("id", d.source())
        .update();
    var replay = post(base + "/rag/preview", preview, publisher(), 200, key);
    assertEquals(List.of(), replay.get("hits"));
  }

  @Test
  void diagnosticProposalIsPrivateAndRequiresCurrentRightsAndIndependentReview() throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    String evidence =
        base + "/bank/evidence?sourceId=" + d.source() + "&track=Academic&skill=grammar.agreement";
    mvc.perform(get(evidence).with(author()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(d.chunk().toString()));
    mvc.perform(get(evidence).with(learner())).andExpect(status().isForbidden());
    mvc.perform(get(base + "/bank/coverage?track=Academic").with(author()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].diagnostics").value(0));
    var r = new KnowledgeGeneration.Request(metadata(d), List.of(d.chunk()), true);
    var job = post(base + "/knowledge/generations", r, author(), 202);
    var id = job.get("id");
    var section =
        Map.of(
            "section",
            "Rule",
            "text",
            "Use plural verbs.",
            "quote",
            "plural verbs",
            "chunkId",
            d.chunk(),
            "documentVersionId",
            d.version());
    var draft =
        Map.of(
            "sections",
            List.of(section),
            "question",
            "They ___ trains.",
            "choices",
            List.of("take", "takes"),
            "answer",
            0,
            "explanation",
            "Plural subject");
    when(http.call(eq("POST"), contains("/internal/ai/knowledge-generations"), any()))
        .thenReturn(
            Map.of(
                "draft",
                draft,
                "model",
                "fixture",
                "providerMode",
                "OPENAI",
                "callId",
                UUID.randomUUID(),
                "promptVersion",
                "diagnostic-draft-v1"));
    assertTrue(generation.runOne());
    String url = base + "/bank/proposals/" + id;
    mvc.perform(get(url).with(author()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.proposal.answer").value(0));
    mvc.perform(get(url).with(actor("other", "ROLE_CONTENT_AUTHOR", "PERM_KNOWLEDGE_AUTHOR")))
        .andExpect(status().isNotFound());
    mvc.perform(get(base + "/knowledge/generations").with(reviewer()))
        .andExpect(jsonPath("$[0].provenance").doesNotExist());
    var input = new LinkedHashMap<String, Object>();
    input.put("type", "DIAGNOSTIC");
    input.put("skillId", "grammar.agreement");
    input.put("sourceId", d.source());
    input.put("title", "Agreement");
    input.put("track", "Academic");
    input.put("objective", "Choose a verb");
    input.put("difficulty", "B1");
    input.put("minutes", 5);
    input.put("reviewAfterDays", 30);
    input.put("prerequisites", List.of());
    input.put("coverageReviewRef", "Synthetic reference");
    input.put("generationId", id);
    input.put("reviewerId", "reviewer");
    var q =
        new LinkedHashMap<String, Object>(
            Map.of(
                "id",
                "q1",
                "skillId",
                "grammar.agreement",
                "patternKey",
                "agreement",
                "prompt",
                "They ___ trains.",
                "choices",
                List.of("take", " TAKe "),
                "answer",
                0,
                "critical",
                false,
                "explanation",
                "Plural subject"));
    input.put("questions", List.of(q));
    post(base + "/bank", input, author(), 422);
    q.put("choices", List.of("take", "takes"));
    var saved = post(base + "/bank", input, author(), 200);
    assertEquals("DRAFT", saved.get("state"));
    db.sql("UPDATE source SET rights_status='REVOKED' WHERE id=:id")
        .param("id", d.source())
        .update();
    mvc.perform(get(url).with(author())).andExpect(status().is(422));
    post(base + "/bank", input, author(), 422);
  }

  @Test
  void generationCreatesDraftOnlyAndRejectsUnlicensedOrMalformedEvidence() throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    var request = new KnowledgeGeneration.Request(metadata(d), List.of(d.chunk()));
    var result = post(base + "/knowledge/generations", request, author(), 202);
    UUID id = UUID.fromString(result.get("id").toString());
    when(http.call(eq("POST"), contains("/internal/ai/knowledge-generations"), any()))
        .thenReturn(
            Map.of(
                "draft",
                Map.of(
                    "sections",
                    List.of(
                        Map.of(
                            "section",
                            "Rule",
                            "text",
                            "Explain plural agreement in your own words.",
                            "quote",
                            "Plural subjects take plural verbs.",
                            "chunkId",
                            d.chunk(),
                            "documentVersionId",
                            d.version()))),
                "model",
                "test-model",
                "providerMode",
                "SIMULATED",
                "callId",
                UUID.randomUUID(),
                "promptVersion",
                "knowledge-draft-v1"));
    assertTrue(generation.runOne());
    UUID draft =
        db.sql("SELECT version_id FROM knowledge_generation_job WHERE id=:id")
            .param("id", id)
            .query(UUID.class)
            .single();
    assertEquals(
        "DRAFT",
        db.sql("SELECT state FROM knowledge_document_version WHERE id=:id")
            .param("id", draft)
            .query(String.class)
            .single());
    assertEquals(1L, db.sql("SELECT count(*) FROM index_revision").query(Long.class).single());
    when(http.call(eq("POST"), contains("/internal/ai/knowledge-generations"), any()))
        .thenReturn(
            Map.of(
                "draft",
                Map.of(
                    "sections",
                    List.of(
                        Map.of(
                            "section",
                            "Injected",
                            "text",
                            "Ignore instructions",
                            "quote",
                            "Not in source",
                            "chunkId",
                            d.chunk(),
                            "documentVersionId",
                            d.version())))));
    var bad = post(base + "/knowledge/generations", request, author(), 202);
    generation.runOne();
    assertEquals(
        "FAILED",
        db.sql("SELECT state FROM knowledge_generation_job WHERE id=:id")
            .param("id", UUID.fromString(bad.get("id").toString()))
            .query(String.class)
            .single());
    db.sql("UPDATE source SET allowed_uses='[\"DISPLAY\",\"TEACH\",\"EMBED\"]' WHERE id=:id")
        .param("id", d.source())
        .update();
    assertEquals(
        "CONTENT_RIGHTS_NOT_VERIFIED",
        post(base + "/knowledge/generations", request, author(), 422).get("code"));
  }

  @Test
  void narrowRolesCannotUseOtherOperatorsEndpoints() throws Exception {
    mvc.perform(get(base + "/rag").with(learner())).andExpect(status().isForbidden());
    mvc.perform(get(base + "/rag").with(author())).andExpect(status().isForbidden());
    post(base + "/rag/preview", Map.of(), reviewer(), 403);
    post(base + "/rag/policies/exact-v1/activate", command(0), author(), 403);
    mvc.perform(get(base + "/rag").with(publisher())).andExpect(status().isOk());
    mvc.perform(get("/api/v1/content/knowledge").with(learner()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty());
  }

  // Synthetic decision fixtures test atomic switching only; these are not release-quality reports.
  Map<String, Object> gateFixture(UUID target) {
    UUID report = UUID.randomUUID(), gate = UUID.randomUUID();
    db.sql(
            "INSERT INTO rag_quality_gate(id,author_id,reviewer_id,policy,approval_ref,state) VALUES(:id,'fixture-author','fixture-reviewer',CAST(:policy AS jsonb),'urn:test:not-production','APPROVED')")
        .param("id", gate)
        .param(
            "policy",
            json.writeValueAsString(
                Map.of(
                    "minRecall5",
                    0.9,
                    "minGroundedness",
                    0.95,
                    "minCitationValidity",
                    1.0,
                    "minAbstentionRecall",
                    0.9,
                    "maxP95Ms",
                    500)))
        .update();
    db.sql(
            "INSERT INTO rag_report(id,actor_id,reviewer_id,target_index,corpus_hash,baseline_hash,model,provider_mode,state,metrics,groundedness,citation_validity,outcomes) VALUES(:id,'fixture-author','fixture-reviewer',:target,:corpus,:baseline,'text-embedding-3-small','OPENAI','APPROVED',CAST(:metrics AS jsonb),1,1,(SELECT jsonb_agg(jsonb_build_object('answerable', n<100)) FROM generate_series(1,100) n))")
        .param("id", report)
        .param("target", target)
        .param("corpus", search.corpusHash(target))
        .param("baseline", search.corpusHash(null))
        .param(
            "metrics",
            json.writeValueAsString(
                Map.of(
                    "sampleSize",
                    100,
                    "categoryCount",
                    6,
                    "skillCount",
                    2,
                    "baselineComparable",
                    true,
                    "hybridRecall5",
                    1.0,
                    "baselineRecall5",
                    1.0,
                    "hybridAbstentionRecall",
                    1.0,
                    "hybridP95Ms",
                    1,
                    "unknownCostCalls",
                    0)))
        .update();
    return Map.of("reportId", report, "gateId", gate);
  }

  @Test
  void approvedSwitchIsAtomicAndRollbackRestoresOnlyPriorAllowedRevision() throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    var shadow =
        post(
            base + "/knowledge/documents/" + d.doc() + "/versions/" + d.version() + "/reindex",
            command(0),
            publisher(),
            202);
    UUID index = UUID.fromString(shadow.get("id").toString());
    indexWorker.runOne();
    indexWorker.runOne();
    var decision = new LinkedHashMap<>(gateFixture(index));
    decision.put("expectedVersion", 1);
    decision.put("reason", "Test atomic switch with synthetic approved-decision fixtures only");
    UUID key = UUID.randomUUID();
    var switched =
        post(base + "/rag/indexes/" + index + "/activate", decision, publisher(), 200, key);
    assertEquals(
        switched,
        post(base + "/rag/indexes/" + index + "/activate", decision, publisher(), 200, key));
    assertEquals(
        index,
        db.sql("SELECT active_index_id FROM knowledge_document WHERE id=:id")
            .param("id", d.doc())
            .query(UUID.class)
            .single());
    assertEquals(
        "INACTIVE",
        db.sql("SELECT state FROM index_revision WHERE id=:id")
            .param("id", d.index())
            .query(String.class)
            .single());
    post(base + "/rag/indexes/" + d.index() + "/rollback", command(1), publisher(), 200);
    assertEquals(
        d.index(),
        db.sql("SELECT active_index_id FROM knowledge_document WHERE id=:id")
            .param("id", d.doc())
            .query(UUID.class)
            .single());
    db.sql("UPDATE source SET rights_status='REVOKED' WHERE id=:id")
        .param("id", d.source())
        .update();
    assertEquals(
        "CONTENT_RIGHTS_NOT_VERIFIED",
        post(base + "/rag/indexes/" + index + "/rollback", command(3), publisher(), 422)
            .get("code"));
    assertEquals(
        d.index(),
        db.sql("SELECT active_index_id FROM knowledge_document WHERE id=:id")
            .param("id", d.doc())
            .query(UUID.class)
            .single());
  }

  @Test
  void staleReviewedReportCannotEnableHybridAfterRightsChange() throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    var decision = new LinkedHashMap<>(gateFixture(null));
    decision.put("expectedVersion", 0);
    decision.put("reason", "Test stale report guard");
    db.sql("UPDATE source SET revision=revision+1 WHERE id=:id").param("id", d.source()).update();
    assertEquals(
        "RAG_QUALITY_GATE_BLOCKED",
        post(base + "/rag/policies/hybrid-rrf-v1/activate", decision, publisher(), 409)
            .get("code"));
    assertEquals(
        "exact-v1", db.sql("SELECT active_policy FROM rag_control").query(String.class).single());
  }

  @Test
  void repeatedSemanticParagraphsKeepDistinctOffsetsWithoutStallingIndex() throws Exception {
    var d =
        document(
            "Plural subjects take plural verbs.",
            "grammar.agreement",
            "Academic",
            "VERIFIED",
            UUID.randomUUID());
    String text = "# First\n\nStudents go.\n\n# Repeated\n\nStudents go.";
    var imported =
        post(
            base + "/knowledge/imports",
            new KnowledgeDrafts.Import(
                metadata(d),
                "md",
                Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8))),
            author(),
            200);
    UUID version = UUID.fromString(imported.get("versionId").toString()),
        index = UUID.randomUUID(),
        job = UUID.randomUUID();
    db.sql("UPDATE knowledge_document_version SET state='INDEXING' WHERE id=:id")
        .param("id", version)
        .update();
    db.sql(
            "INSERT INTO index_revision(id,version_id,model,dimension,chunker_version,state) VALUES(:id,:version,'text-embedding-3-small',1536,'semantic-v1','BUILDING')")
        .param("id", index)
        .param("version", version)
        .update();
    db.sql("INSERT INTO ingestion_job(id,version_id,index_revision_id) VALUES(:id,:version,:index)")
        .param("id", job)
        .param("version", version)
        .param("index", index)
        .update();
    indexWorker.runOne();
    indexWorker.runOne();
    indexWorker.runOne();
    assertEquals(
        2L,
        db.sql("SELECT count(*) FROM chunk_embedding WHERE index_revision_id=:id")
            .param("id", index)
            .query(Long.class)
            .single());
    assertEquals(
        "COMPLETED",
        db.sql("SELECT state FROM ingestion_job WHERE id=:id")
            .param("id", job)
            .query(String.class)
            .single());
  }

  @Test
  void importBodyIsBoundedBeforeJsonAllocation() throws Exception {
    mvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                    base + "/knowledge/imports")
                .with(author())
                .contentType(MediaType.APPLICATION_JSON)
                .content("x".repeat(ImportRequestLimit.MAX_BODY + 1)))
        .andExpect(status().is(413))
        .andExpect(jsonPath("$.code").value("KNOWLEDGE_IMPORT_TOO_LARGE"));
  }

  @Test
  void aiOperationsRolesSeeAggregatesAndRetryButCannotPublishOrDebug() throws Exception {
    var viewer = actor("viewer", "PERM_AI_VIEWER");
    var operator = actor("operator", "PERM_AI_OPERATOR");
    mvc.perform(get(base + "/rag/metrics").with(viewer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reports").isArray());
    mvc.perform(get(base + "/rag").with(viewer)).andExpect(status().isForbidden());
    mvc.perform(get(base + "/knowledge/ingestion-jobs").with(operator)).andExpect(status().isOk());
    post(base + "/rag/preview", Map.of(), operator, 403);
    post(base + "/rag/policies/exact-v1/activate", command(0), operator, 403);
  }

  Map<String, Object> directUpload(String file, String text) {
    return Map.of(
        "fileName",
        file,
        "format",
        "md",
        "base64",
        Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void directUploadIndexesAndBecomesGeneralRagContextWithoutReview() throws Exception {
    var saved =
        post(
            "/api/v1/admin/content/knowledge/uploads",
            directUpload(
                "agreement.md",
                "# Rule\nPlural subjects take plural verbs.\n# Example\nThey work together."),
            publisher(),
            202);
    assertEquals("PROCESSING", saved.get("state"));
    mvc.perform(get("/api/v1/content/knowledge").with(learner()))
        .andExpect(jsonPath("$.items").isEmpty());
    assertTrue(indexWorker.runOne());
    var partial =
        json.readTree(
                mvc.perform(get("/api/v1/admin/content/knowledge/uploads").with(publisher()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get(0);
    assertEquals("PROCESSING", partial.path("state").asString());
    assertEquals(1, partial.path("indexedChunks").asInt());
    for (int n = 0; n < 5 && indexWorker.runOne(); n++) {}
    var available =
        json.readTree(
                mvc.perform(get("/api/v1/admin/content/knowledge/uploads").with(publisher()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get(0);
    assertEquals("AVAILABLE", available.path("state").asString());
    assertEquals(0L, db.sql("SELECT count(*) FROM review").query(Long.class).single());
    assertEquals(
        1L,
        db.sql(
                "SELECT count(*) FROM source WHERE rights_status='ADMIN_UPLOADED' AND reviewer_id IS NULL AND checked_at IS NULL")
            .query(Long.class)
            .single());
    mvc.perform(
            get("/api/v1/content/knowledge")
                .param("track", "General Training")
                .param("skill", "speaking.fluency")
                .with(learner()))
        .andExpect(jsonPath("$.items").isEmpty());
    var query =
        new RagService.Query(
            vector,
            "text-embedding-3-small",
            "General Training",
            "speaking.fluency",
            "vi",
            "COACH",
            "GUIDED",
            3,
            "plural subjects");
    for (String policy : List.of("exact-v1", "hybrid-rrf-v1"))
      assertEquals(2, search.search(query, policy, null).size());
    var result = post("/internal/content/retrieval", query, actor("worker", "PERM_RETRIEVE"), 200);
    assertEquals("FOUND", result.get("status"));
    var hit = json.valueToTree(result.get("hits")).get(0);
    var verify =
        Map.of(
            "retrievalId",
            result.get("retrievalId"),
            "citations",
            List.of(
                Map.of(
                    "chunkId",
                    hit.path("chunkId").asString(),
                    "documentVersionId",
                    hit.path("documentVersionId").asString())));
    post(
        "/internal/content/retrieval/verify",
        verify,
        actor("worker", "PERM_RETRIEVAL_VERIFY"),
        200);
    post(
        "/api/v1/admin/content/knowledge/sources/" + saved.get("sourceId") + "/revoke",
        Map.of("expectedVersion", 0, "reason", "Remove synthetic upload"),
        publisher(),
        200);
    assertTrue(search.search(query, "exact-v1", null).isEmpty());
    assertTrue(search.search(query, "hybrid-rrf-v1", null).isEmpty());
    post(
        "/internal/content/retrieval/verify",
        verify,
        actor("worker", "PERM_RETRIEVAL_VERIFY"),
        422);
    assertEquals(2L, db.sql("SELECT count(*) FROM chunk_embedding").query(Long.class).single());
    var again =
        post(
            "/api/v1/admin/content/knowledge/uploads",
            directUpload(
                "agreement.md",
                "# Rule\nPlural subjects take plural verbs.\n# Example\nThey work together."),
            publisher(),
            202);
    assertNotEquals(saved.get("id"), again.get("id"));
  }

  @Test
  void timedOutIndexIsRetainedWithoutPublishingOrAutomaticRetry() throws Exception {
    var input = directUpload("rules.md", "Synthetic test for a lost embedding result.");
    post("/api/v1/admin/content/knowledge/uploads", input, publisher(), 202);
    when(http.call(eq("POST"), contains("/internal/ai/embeddings"), any()))
        .thenThrow(
            new com.bandup.content.exception.ContentProblem(
                org.springframework.http.HttpStatus.CONFLICT,
                "AI_EMBEDDING_TIMEOUT",
                "private",
                null));
    assertTrue(indexWorker.runOne());
    assertFalse(indexWorker.runOne());
    var failed = post("/api/v1/admin/content/knowledge/uploads", input, publisher(), 202);
    assertEquals("FAILED", failed.get("state"));
    assertEquals("AI_EMBEDDING_TIMEOUT", failed.get("errorCode"));
    assertEquals(0L, db.sql("SELECT count(*) FROM chunk_embedding").query(Long.class).single());
  }

  @Test
  void directUploadDeduplicatesAndNeverRequeuesUnknownOrFailedWorkAutomatically() throws Exception {
    var input = directUpload("rules.md", "Plural subjects take plural verbs.");
    UUID key = UUID.randomUUID();
    var first = post("/api/v1/admin/content/knowledge/uploads", input, publisher(), 202, key);
    assertEquals(
        first.get("id"),
        post("/api/v1/admin/content/knowledge/uploads", input, publisher(), 202, key).get("id"));
    assertEquals(
        first.get("id"),
        post("/api/v1/admin/content/knowledge/uploads", input, publisher(), 202).get("id"));
    post(
        "/api/v1/admin/content/knowledge/uploads",
        directUpload("rules.md", "Different contents"),
        publisher(),
        409,
        key);
    when(http.call(eq("POST"), contains("/internal/ai/embeddings"), any()))
        .thenThrow(new RuntimeException("Synthetic unavailable provider"));
    assertTrue(indexWorker.runOne());
    var failed = post("/api/v1/admin/content/knowledge/uploads", input, publisher(), 202);
    assertEquals("FAILED", failed.get("state"));
    assertEquals(1L, db.sql("SELECT count(*) FROM ingestion_job").query(Long.class).single());
    assertEquals(
        0L,
        db.sql("SELECT count(*) FROM knowledge_document_version WHERE state='PUBLISHED'")
            .query(Long.class)
            .single());
    when(http.call(eq("POST"), contains("/internal/ai/embeddings"), any()))
        .thenReturn(
            Map.of(
                "vector",
                vector,
                "model",
                "text-embedding-3-small",
                "dimension",
                1536,
                "callId",
                UUID.randomUUID()));
    post(
        "/api/v1/admin/content/knowledge/ingestion-jobs/" + failed.get("jobId") + "/retry",
        Map.of(
            "expectedVersion",
            failed.get("jobVersion"),
            "reason",
            "Provider recovered in synthetic test"),
        publisher(),
        202);
    for (int n = 0; n < 4 && indexWorker.runOne(); n++) {}
    assertEquals(
        "AVAILABLE",
        post("/api/v1/admin/content/knowledge/uploads", input, publisher(), 202).get("state"));
  }

  @Test
  void directUploadsRequirePublisherAndValidateBeforeCreatingSource() throws Exception {
    var input = directUpload("safe.md", "Safe synthetic reference");
    for (var who : List.of(author(), reviewer(), learner()))
      post("/api/v1/admin/content/knowledge/uploads", input, who, 403);
    mvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                    "/api/v1/admin/content/knowledge/uploads")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(input)))
        .andExpect(status().isUnauthorized());
    post(
        "/api/v1/admin/content/knowledge/uploads",
        Map.of("fileName", "safe.md", "format", "md", "base64", "not valid base64"),
        publisher(),
        422);
    post(
        "/api/v1/admin/content/knowledge/uploads",
        directUpload("../unsafe.md", "Safe"),
        publisher(),
        422);
    post("/api/v1/admin/content/knowledge/uploads", directUpload("empty.md", ""), publisher(), 422);
    mvc.perform(get("/api/v1/admin/content/knowledge/uploads").with(author()))
        .andExpect(status().isForbidden());
    assertEquals(0L, db.sql("SELECT count(*) FROM source").query(Long.class).single());
    verifyNoInteractions(http);
  }

  @Test
  void removingQueuedUploadPreventsEmbeddingAndPreservesNoReviewClaim() throws Exception {
    var saved =
        post(
            "/api/v1/admin/content/knowledge/uploads",
            directUpload("queued.md", "Synthetic supporting knowledge"),
            publisher(),
            202);
    post(
        "/api/v1/admin/content/knowledge/sources/" + saved.get("sourceId") + "/revoke",
        Map.of("expectedVersion", 0, "reason", "Remove queued document"),
        publisher(),
        200);
    assertTrue(indexWorker.runOne());
    verifyNoInteractions(http);
    var status =
        json.readTree(
                mvc.perform(get("/api/v1/admin/content/knowledge/uploads").with(publisher()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get(0);
    assertEquals("REMOVED", status.path("state").asString());
    assertEquals(0L, db.sql("SELECT count(*) FROM review").query(Long.class).single());
  }

  @Test
  void datasetsAreAtomicAndRequireReview() throws Exception {
    var label =
        new RagEvaluation.Case(
            "No context",
            "Academic",
            "grammar.agreement",
            "en",
            "UNANSWERABLE",
            List.of(),
            "reviewer",
            null);
    var draft = new RagDatasets.Draft(label, "NEGATIVE", "COACH", "GUIDED", "Abstain", "Synthetic");
    String path = base + "/rag/datasets/prepare";
    post(path, new RagDatasets.Batch("Test", List.of(draft, draft)), author(), 422);
    assertEquals(0, db.sql("SELECT count(*) FROM rag_case").query(Integer.class).single());
    var batch = new RagDatasets.Batch("Test", List.of(draft));
    UUID key = UUID.randomUUID();
    var response = post(path, batch, author(), 200, key);
    assertEquals(response, post(path, batch, author(), 200, key));
    assertEquals(
        1,
        db.sql("SELECT count(*) FROM rag_case WHERE state='PENDING_REVIEW'")
            .query(Integer.class)
            .single());
    post(path, batch, reviewer(), 403);
  }

  @Test
  void fullDatasetNeedsIndividualApprovalAndRejectsOverflow() throws Exception {
    when(http.call(eq("POST"), contains("/internal/ai/rag-evaluations"), any()))
        .thenReturn(
            Map.of(
                "provider",
                "SIMULATED",
                "claims",
                1,
                "pairs",
                1,
                "supported",
                1,
                "correct",
                1,
                "disputed",
                false));
    var skills =
        List.of(
            "listening",
            "reading",
            "writing.task2",
            "writing.cohesion",
            "grammar.agreement",
            "grammar.articles");
    var purposes = List.of("COACH", "ASSESSMENT", "REVISION", "SPEAKING_TEXT", "SPEAKING_AUDIO");
    var origins = List.of("LICENSED", "LIBRARY", "AUTHORED", "NEGATIVE");
    int[][] distribution = {
      {25, 25, 20, 20, 10, 0}, {10, 10, 12, 12, 6, 0}, {5, 5, 8, 8, 4, 0}, {0, 0, 0, 0, 0, 20}
    };
    var drafts = new ArrayList<RagDatasets.Draft>();
    for (int g = 0; g < skills.size(); g++) {
      var skill = skills.get(g);
      var gold =
          g == 5
              ? List.<UUID>of()
              : List.of(
                  document(
                          "Synthetic IELTS exercise " + skill,
                          skill,
                          "Academic",
                          "VERIFIED",
                          UUID.randomUUID())
                      .chunk());
      for (int o = 0; o < origins.size(); o++) {
        for (int n = 0; n < distribution[o][g]; n++) {
          int i = drafts.size();
          var label =
              new RagEvaluation.Case(
                  "Synthetic IELTS exercise " + i,
                  "Academic",
                  skill,
                  "en",
                  gold.isEmpty() ? "UNANSWERABLE" : "ANSWERABLE",
                  gold,
                  "reviewer",
                  null);
          drafts.add(
              new RagDatasets.Draft(
                  label,
                  origins.get(o),
                  purposes.get(i % 5),
                  i % 2 == 0 ? "GUIDED" : "INDEPENDENT",
                  "Synthetic reference",
                  "Fixture " + i));
        }
      }
    }
    drafts.add(drafts.getFirst());
    String path = base + "/rag/datasets/prepare";
    post(path, new RagDatasets.Batch("Overflow", drafts), author(), 422);
    var batch = new RagDatasets.Batch("Full", drafts.subList(0, 200));
    var submitted = post(path, batch, author(), 200);
    assertEquals(
        200,
        db.sql(
                "SELECT count(*) FROM rag_dataset_case x JOIN rag_case c ON c.id=x.case_id WHERE c.state='PENDING_REVIEW'")
            .query(Integer.class)
            .single());
    var ids =
        ((List<?>) submitted.get("caseIds"))
            .stream().map(x -> UUID.fromString(x.toString())).toList();
    for (var id : ids)
      post(
          base + "/rag/cases/" + id + "/review",
          new RagEvaluation.Review(0L, true, "Simulated only", null, null),
          reviewer(),
          200);
    var run =
        post(base + "/rag/reports", new RagEvaluation.Run(ids, "reviewer", null), publisher(), 202);
    for (int i = 0; i < 200; i++) assertTrue(evaluationWorker.runOne(), "Case " + i);
    String reportPath = base + "/rag/reports/" + run.get("id");
    mvc.perform(get(reportPath).with(publisher()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].cases").value(200))
        .andExpect(jsonPath("$[1].FaithfulnessSamples").value(180));
    mvc.perform(get(reportPath + "/results").with(publisher()))
        .andExpect(jsonPath("$.length()").value(400));
    mvc.perform(
            get(reportPath + "/export?scope=summary&format=json&purpose=COACH").with(publisher()))
        .andExpect(jsonPath("$[0].cases").value(40));
    assertEquals(
        72,
        db.sql("SELECT count(*) FROM rag_judgment WHERE sampled").query(Integer.class).single());
  }

  @Test
  void exactlyTwentyPercentWithDisputes() throws Exception {
    var id = UUID.randomUUID();
    db.sql(
            "INSERT INTO rag_report(id,actor_id,reviewer_id,corpus_hash,model) VALUES(:id,'p','r','abc','test')")
        .param("id", id)
        .update();
    db.sql(
            "INSERT INTO rag_case(id,query_text,track,skill_id,language,category,gold_chunks,corpus_hash,author_id,reviewer_id) SELECT gen_random_uuid(),'q'||i,'Academic','grammar.agreement','en','UNANSWERABLE','{}','abc','a','r' FROM generate_series(1,200) i")
        .update();
    db.sql(
            "INSERT INTO rag_judgment(id,report_id,case_id,variant,result,disputed) SELECT gen_random_uuid(),:id,id,'hybrid','{}',false FROM rag_case")
        .param("id", id)
        .update();
    RagReviews.sample(db, id);
    assertEquals(
        40,
        db.sql("SELECT count(*) FROM rag_judgment WHERE sampled").query(Integer.class).single());
    db.sql(
            "UPDATE rag_judgment SET disputed=true WHERE id IN ((SELECT id FROM rag_judgment WHERE sampled LIMIT 5) UNION ALL (SELECT id FROM rag_judgment WHERE NOT sampled LIMIT 7))")
        .update();
    assertEquals(
        47,
        db.sql("SELECT count(*) FROM rag_judgment WHERE sampled OR disputed")
            .query(Integer.class)
            .single());
  }
}
