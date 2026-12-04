package com.bandup.content;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"bandup.security.issuer=https://identity.example/realms/bandup","bandup.security.jwk-set-uri=https://identity.example/certs"})
@AutoConfigureMockMvc @Testcontainers
class ContentIntegrationTest {
    @Container @ServiceConnection static PostgreSQLContainer postgres=new PostgreSQLContainer("postgres:17.12-alpine");
    @Autowired MockMvc mvc;
    @Autowired tools.jackson.databind.ObjectMapper mapper;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient db;
    private RequestPostProcessor identity(String subject,String...grants){return jwt().jwt(j->j.subject(subject).claim("resource_access",Map.of("bandup-content",Map.of("roles",Arrays.stream(grants).filter(g->g.startsWith("PERM_")).map(g->g.substring(5)).toList())))).authorities(Arrays.stream(grants).map(SimpleGrantedAuthority::new).toArray(SimpleGrantedAuthority[]::new));}
    private RequestPostProcessor author(){return identity("author","ROLE_CONTENT_AUTHOR","PERM_KNOWLEDGE_AUTHOR");}
    private RequestPostProcessor reviewer(){return identity("reviewer","ROLE_CONTENT_REVIEWER","PERM_KNOWLEDGE_REVIEWER");}
    private RequestPostProcessor publisher(){return identity("publisher","PERM_KNOWLEDGE_PUBLISHER");}
    private RequestPostProcessor learner(){return identity("learner","ROLE_LEARNER");}
    private Map<String,Object> parse(String json){return mapper.readValue(json,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});}
    private Map<String,Object> postJson(String path,Object data,RequestPostProcessor who,int status) throws Exception {
        var response=mvc.perform(post(path).with(who).header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(data)))
            .andExpect(status().is(status)).andReturn().getResponse();return parse(response.getContentAsString());
    }
    private Map<String,Object> source(boolean verified) throws Exception {
        var src=postJson("/api/v1/admin/content/knowledge/sources",Map.of("uri","urn:bandup:test:"+UUID.randomUUID(),"title","Test-only original","author","Synthetic fixture","allowedUses",List.of("DISPLAY","EMBED","TEACH"),"license","Synthetic fixture only","terms","Testing only, not corpus authorization","permissionRef","Synthetic integration fixture only","attribution","Test content","reviewerId","reviewer"),author(),200);
        if(verified)postJson("/api/v1/admin/content/knowledge/sources/"+src.get("id")+"/review",Map.of("expectedVersion",0,"approved",true,"evidence","Test-only independent identity verifies fixture permission"),reviewer(),200);
        return src;
    }
    private Map<String,Object> draft(Object source, Object item) {
        var p=new HashMap<String,Object>();p.put("sourceId",source);if(item!=null)p.put("itemId",item);
        p.putAll(Map.of("skillId","writing.task2","track","Academic","type","WRITING_TASK_2","language","en","title","Test transport question","objective","Support a position","difficulty","practice","prompt","Should a town prioritise buses or new roads? Explain your position with reasons.","minutes",40,"minWords",250));p.put("reviewerId","reviewer");return p;
    }
    private String versionPath(Map<String,Object> row){return "/api/v1/admin/content/items/"+row.get("id")+"/versions/"+row.get("versionId");}
    private Map<String,Object> publish(Map<String,Object> src) throws Exception {
        var row=postJson("/api/v1/admin/content/items",draft(src.get("id"),null),author(),200);String path=versionPath(row);
        postJson(path+"/submit",Map.of("expectedVersion",0,"reason","Ready for independent review"),author(),200);
        postJson(path+"/review",Map.of("expectedVersion",1,"approved",true,"evidence","Synthetic test review, not a real corpus review"),reviewer(),200);
        postJson(path+"/publish",Map.of("expectedVersion",2,"reason","Publish only within test database"),publisher(),200);return row;
    }
    @Test void rightsAndIndependentReviewGatePublishedCatalogAndPreventAnswerLeakage() throws Exception {
        var src=source(false);var row=postJson("/api/v1/admin/content/items",draft(src.get("id"),null),author(),200);String path=versionPath(row);
        mvc.perform(get("/api/v1/content/items/"+row.get("id")).with(learner())).andExpect(status().isNotFound());
        postJson(path+"/submit",Map.of("expectedVersion",0,"reason","Try unknown rights"),author(),422);
        postJson("/api/v1/admin/content/knowledge/sources/"+src.get("id")+"/review",Map.of("expectedVersion",0,"approved",true,"evidence","Test rights verified"),reviewer(),200);
        postJson(path+"/publish",Map.of("expectedVersion",0,"reason","Try without review"),publisher(),409);
        postJson(path+"/submit",Map.of("expectedVersion",0,"reason","Submit"),author(),200);
        postJson(path+"/review",Map.of("expectedVersion",1,"approved",true,"evidence","Test independent review"),identity("author","ROLE_CONTENT_REVIEWER","PERM_KNOWLEDGE_REVIEWER"),403);
        postJson(path+"/review",Map.of("expectedVersion",1,"approved",true,"evidence","Not assigned"),identity("intruder","ROLE_CONTENT_REVIEWER","PERM_KNOWLEDGE_REVIEWER"),403);
        postJson(path+"/review",Map.of("expectedVersion",1,"approved",true,"evidence","Test independent review"),reviewer(),200);
        postJson(path+"/publish",Map.of("expectedVersion",2,"reason","Publish"),publisher(),200);
        db.sql("INSERT INTO answer_key(question_id,answer,explanation) SELECT id,'SECRET_KEY','SECRET_EXPLANATION' FROM question WHERE version_id=:id")
            .param("id",UUID.fromString(row.get("versionId").toString())).update();
        String body=mvc.perform(get("/api/v1/content/items/"+row.get("id")).with(learner())).andExpect(status().isOk()).andExpect(jsonPath("$.versionId").value(row.get("versionId").toString())).andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("SECRET"));assertFalse(body.contains("reviewer"));
        String catalog=mvc.perform(get("/api/v1/content/items").param("skill","writing.task2").param("type","WRITING_TASK_2").with(learner())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(catalog.contains("SECRET"));assertFalse(catalog.contains("answer"));
    }
    @Test void publishedPayloadIsImmutableAndNewActivationRetainsOldVersion() throws Exception {
        var row=publish(source(true));var id=UUID.fromString(row.get("versionId").toString());
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.sql("UPDATE content_version SET title='overwrite' WHERE id=:id").param("id",id).update());
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.sql("DELETE FROM content_version WHERE id=:id").param("id",id).update());
        var source=db.sql("SELECT source_id FROM content_version WHERE id=:id").param("id",id).query(UUID.class).single();
        var next=postJson("/api/v1/admin/content/items",draft(source,row.get("id")),author(),200);assertEquals(2,((Number)next.get("revision")).intValue());
        String path=versionPath(next);postJson(path+"/submit",Map.of("expectedVersion",0,"reason","Submit"),author(),200);
        postJson(path+"/review",Map.of("expectedVersion",1,"approved",true,"evidence","Independent test review"),reviewer(),200);
        postJson(path+"/publish",Map.of("expectedVersion",2,"reason","Activate new revision"),publisher(),200);
        mvc.perform(get("/api/v1/content/items/"+row.get("id")).with(learner())).andExpect(jsonPath("$.revision").value(2));
        mvc.perform(get("/api/v1/content/items/"+row.get("id")).param("versionId",id.toString()).with(learner())).andExpect(status().isNotFound());
        assertEquals(1L,db.sql("SELECT count(*) FROM content_version WHERE id=:id AND state='PUBLISHED'").param("id",id).query(Long.class).single());
        String operatorList=mvc.perform(get("/api/v1/admin/content/items").with(publisher())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(operatorList.contains(next.get("versionId").toString()));
        mvc.perform(get(versionPath(next)).with(publisher())).andExpect(status().isOk());
        postJson(versionPath(next)+"/retire",Map.of("expectedVersion",3,"reason","Retire the active test revision"),publisher(),200);
        mvc.perform(get("/api/v1/content/items/"+row.get("id")).with(learner())).andExpect(status().isNotFound());
    }
    @Test void expiredRightsBlockNewDeliveryAndFuturePublish() throws Exception {
        var src=source(true);var row=publish(src);
        db.sql("UPDATE source SET expires_at=now()-interval '1 second' WHERE id=:id").param("id",UUID.fromString(src.get("id").toString())).update();
        mvc.perform(get("/api/v1/content/items/"+row.get("id")).with(learner())).andExpect(status().isNotFound());
        var draft=postJson("/api/v1/admin/content/items",draft(src.get("id"),null),author(),200);
        postJson(versionPath(draft)+"/submit",Map.of("expectedVersion",0,"reason","Expired rights"),author(),422);
    }
    @Test void idempotencyAndVersionConflictsDoNotRepeatAuditOrOverwrite() throws Exception {
        var input=draft(source(true).get("id"),null);UUID key=UUID.randomUUID();String json=mapper.writeValueAsString(input);String path="/api/v1/admin/content/items";
        String first=mvc.perform(post(path).with(author()).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mvc.perform(post(path).with(author()).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isOk()).andExpect(jsonPath("$.versionId").value(parse(first).get("versionId")));
        input.put("title","different");mvc.perform(post(path).with(author()).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(input))).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        var row=parse(first);postJson(versionPath(row)+"/submit",Map.of("expectedVersion",9,"reason","Stale"),author(),409);
        assertEquals(1L,db.sql("SELECT count(*) FROM content_audit WHERE target_id=:id").param("id",UUID.fromString(row.get("versionId").toString())).query(Long.class).single());
    }
    @Test void knowledgeChunksPreserveHashAndOffsetsAndNeverBecomeRetrievableInM3() throws Exception {
        var src=source(true);var body=Map.of("sourceId",src.get("id"),"skillId","grammar.agreement","track","Academic","language","en","title","Test agreement","objective","Match subject and verb","reviewerId","reviewer","chunks",List.of(Map.of("section","Agreement","text","A singular subject takes a singular verb. Example: the learner writes."),Map.of("section","Exception","text","Do not choose the verb from a nearby plural modifier.")));
        var doc=postJson("/api/v1/admin/content/knowledge/documents",body,author(),200);String path="/api/v1/admin/content/knowledge/documents/"+doc.get("id")+"/versions/"+doc.get("versionId");
        postJson(path+"/submit",Map.of("expectedVersion",0,"reason","Submit curated chunks"),author(),200);
        postJson(path+"/review",Map.of("expectedVersion",1,"approved",true,"evidence","Synthetic independent grammar review"),reviewer(),200);
        mvc.perform(get("/api/v1/admin/content/knowledge/documents/"+doc.get("id")).with(author())).andExpect(status().isOk()).andExpect(jsonPath("$.retrievable").value(false)).andExpect(jsonPath("$.versions[0].state").value("APPROVED"));
        var id=UUID.fromString(doc.get("versionId").toString());String markdown=db.sql("SELECT markdown FROM knowledge_document_version WHERE id=:id").param("id",id).query(String.class).single();
        for(var c:db.sql("SELECT * FROM knowledge_chunk WHERE version_id=:id ORDER BY ordinal").param("id",id).query().listOfRows()){
            String text=(String)c.get("text");assertEquals(text,markdown.substring(((Number)c.get("start_offset")).intValue(),((Number)c.get("end_offset")).intValue()));assertEquals(ContentController.hash(text),c.get("text_hash"));
        }
        mvc.perform(post(path+"/publish").with(publisher()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/content/knowledge/documents/"+doc.get("id")).with(learner())).andExpect(status().isForbidden());
    }
    @Test void rolesValidationAndOwnerIsolationRejectForgedAccess() throws Exception {
        mvc.perform(get("/api/v1/content/skills")).andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/content/retrieval").with(learner())).andExpect(status().isForbidden());
        postJson("/api/v1/admin/content/items",Map.of(),identity("admin","ROLE_ADMIN"),403);
        postJson("/api/v1/admin/content/items",Map.of(),identity("author","ROLE_CONTENT_AUTHOR"),403);
        postJson("/api/v1/admin/content/items",Map.of(),author(),422);
        mvc.perform(get("/api/v1/content/items").param("limit","0").with(learner())).andExpect(status().is(422));
        mvc.perform(get("/api/v1/content/items/not-a-uuid").with(learner())).andExpect(status().isBadRequest());
        var input=draft(source(true).get("id"),null);input.put("reviewerId","author");postJson("/api/v1/admin/content/items",input,author(),403);
        var row=postJson("/api/v1/admin/content/items",draft(source(true).get("id"),null),author(),200);
        mvc.perform(get(versionPath(row)).with(identity("other","ROLE_CONTENT_AUTHOR","PERM_KNOWLEDGE_AUTHOR"))).andExpect(status().isNotFound());
    }
    @Test void taxonomyAndCursorPaginationAreRepeatableAndBounded() throws Exception {
        var src=source(true);publish(src);publish(src);
        String body=mvc.perform(get("/api/v1/content/items").param("limit","1").with(learner())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var page=parse(body);assertEquals(1,((List<?>)page.get("items")).size());assertNotNull(page.get("nextCursor"));
        String second=mvc.perform(get("/api/v1/content/items").param("limit","1").param("cursor",page.get("nextCursor").toString()).with(learner())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertNotEquals(body,second);
        var f=org.flywaydb.core.Flyway.configure().dataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword()).load();assertEquals(0,f.migrate().migrationsExecuted);
        assertEquals(9L,db.sql("SELECT count(*) FROM skill").query(Long.class).single());
    }
    @Test void candidateCorpusImportsAsDraftsAndDoesNotSelfApprove() throws Exception {
        var fixture=mapper.readTree(java.nio.file.Files.readString(java.nio.file.Path.of("../../content/seed-v1/manifest.json")));
        assertEquals("PENDING_HUMAN_REVIEW",fixture.get("reviewStatus").asString());
        assertEquals(10,fixture.get("prompts").size());assertEquals(10,fixture.get("knowledge").size());
        var src=source(false);
        for(String category:List.of("prompts","knowledge")) for(var entry:fixture.get(category)){
            var body=parse(entry.get("draft").toString());body.put("sourceId",src.get("id"));body.put("reviewerId","reviewer");
            String path=category.equals("prompts")?"/api/v1/admin/content/items":"/api/v1/admin/content/knowledge/documents";
            var result=postJson(path,body,author(),200);assertEquals("DRAFT",result.get("state"));
        }
        assertEquals(0L,db.sql("SELECT count(*) FROM content_version WHERE source_id=:id AND state='PUBLISHED'").param("id",UUID.fromString(src.get("id").toString())).query(Long.class).single());
    }
    @Test void additiveTaxonomyUpgradePreservesExistingSourceAndDraft() throws Exception {
        var configuration=org.flywaydb.core.Flyway.configure().dataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword()).schemas("content_upgrade").defaultSchema("content_upgrade");
        configuration.target("1").load().migrate();
        try(var connection=java.sql.DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());var statement=connection.createStatement()){
            statement.execute("INSERT INTO content_upgrade.source(id,uri,title,author,rights_status,allowed_uses,license,terms,permission_ref,attribution,created_by) VALUES ('00000000-0000-0000-0000-000000000001','urn:test','Existing','Existing','UNKNOWN','[]','Pending','Pending','Pending','Existing','existing')");
            configuration.target(org.flywaydb.core.api.MigrationVersion.LATEST).load().migrate();
            try(var rows=statement.executeQuery("SELECT title FROM content_upgrade.source WHERE id='00000000-0000-0000-0000-000000000001'")){assertTrue(rows.next());assertEquals("Existing",rows.getString(1));}
        }
    }
    @Test void concurrentCommandRetriesHaveOneEffectiveRevision() throws Exception {
        var body=mapper.writeValueAsString(draft(source(true).get("id"),null));var key=UUID.randomUUID();
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(4)){
            var calls=new ArrayList<java.util.concurrent.Callable<String>>();
            for(int i=0;i<8;i++)calls.add(()->mvc.perform(post("/api/v1/admin/content/items").with(author()).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            var ids=new HashSet<String>();for(var future:pool.invokeAll(calls))ids.add(parse(future.get()).get("versionId").toString());
            assertEquals(1,ids.size());
            assertEquals(1L,db.sql("SELECT count(*) FROM content_audit WHERE target_id=:id").param("id",UUID.fromString(ids.iterator().next())).query(Long.class).single());
        }
    }
}
