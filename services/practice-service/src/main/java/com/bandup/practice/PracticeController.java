package com.bandup.practice;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController @RequestMapping("/api/v1/practice") @PreAuthorize("hasRole('LEARNER')")
class PracticeController {
    private final JdbcClient db;private final ObjectMapper mapper;private final ContentClient content;
    PracticeController(JdbcClient db,ObjectMapper mapper,ContentClient content){this.db=db;this.mapper=mapper;this.content=content;}
    record SessionInput(@NotNull @Pattern(regexp="GUIDED|INDEPENDENT") String mode,@NotNull @Pattern(regexp="Academic|General Training") String track){}
    record AttemptInput(@NotNull UUID sessionId,@NotNull UUID contentId,@NotNull UUID contentVersionId,UUID previousAttemptId){}
    record DraftInput(@NotNull @Size(max=100000) String text,@NotNull @PositiveOrZero Long expectedRevision){}
    record SubmitInput(@NotNull @PositiveOrZero Long expectedRevision){}
    @PostMapping("/sessions") @Transactional
    Map<String,Object> session(@AuthenticationPrincipal Jwt jwt,@RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody SessionInput input){
        return command(jwt,key,"session",input,()->{
            UUID id=UUID.randomUUID();db.sql("INSERT INTO practice_session(id,owner_id,mode,track) VALUES(:id,:owner,:mode,:track)").param("id",id).param("owner",jwt.getSubject()).param("mode",input.mode()).param("track",input.track()).update();
            return Map.of("id",id,"mode",input.mode(),"track",input.track());});
    }
    @PostMapping("/attempts") @Transactional
    Map<String,Object> start(@AuthenticationPrincipal Jwt jwt,@RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody AttemptInput input){
        return command(jwt,key,"attempt",input,()->{
            var session=one("SELECT to_jsonb(s)::text FROM practice_session s WHERE id=:id AND owner_id=:owner",Map.of("id",input.sessionId(),"owner",jwt.getSubject()));
            if(input.previousAttemptId()!=null){var previous=owned(jwt,input.previousAttemptId(),false);if(!previous.get("state").equals("SUBMITTED")||!previous.get("content_id").toString().equals(input.contentId().toString()))throw problem(409,"PRACTICE_STEP_NOT_READY","A reattempt must reference an owned submitted attempt of this content item.");}
            var snapshot=content.current(jwt,input.contentId(),input.contentVersionId());
            if(!session.get("track").equals(snapshot.get("track")))throw problem(422,"VALIDATION_FAILED","Choose content matching the session track.");
            if(!Set.of("WRITING_TASK_1","WRITING_TASK_2").contains(snapshot.get("type")))throw problem(422,"VALIDATION_FAILED","This practice flow supports writing only.");
            UUID id=UUID.randomUUID();
            db.sql("""
                INSERT INTO attempt(id,session_id,owner_id,content_id,content_version_id,content_version,skill_id,track,content_type,content_snapshot,previous_attempt_id)
                VALUES(:id,:session,:owner,:content,:version,:revision,:skill,:track,:type,CAST(:snapshot AS jsonb),:previous)
                """).param("id",id).param("session",input.sessionId()).param("owner",jwt.getSubject()).param("content",input.contentId()).param("version",input.contentVersionId())
                .param("revision",snapshot.get("revision")).param("skill",snapshot.get("skillId")).param("track",snapshot.get("track")).param("type",snapshot.get("type"))
                .param("snapshot",json(snapshot)).param("previous",input.previousAttemptId()).update();
            db.sql("INSERT INTO response(attempt_id) VALUES(:id)").param("id",id).update();return read(jwt,id);
        });
    }
    @GetMapping("/attempts/{id}")
    Map<String,Object> get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,HttpServletRequest request){return read(jwt,id);}
    @GetMapping("/attempts")
    List<Map<String,Object>> attempts(@AuthenticationPrincipal Jwt jwt,@RequestParam UUID contentVersionId){
        return rows("SELECT jsonb_build_object('id',a.id,'state',a.state,'revision',a.revision,'startedAt',a.started_at,'submittedAt',a.submitted_at)::text FROM attempt a WHERE owner_id=:owner AND content_version_id=:version ORDER BY started_at DESC,id LIMIT 50",Map.of("owner",jwt.getSubject(),"version",contentVersionId));
    }
    @PatchMapping("/attempts/{id}/draft") @Transactional
    Map<String,Object> save(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@Valid @RequestBody DraftInput input){
        var row=owned(jwt,id,true);draft(row);revision(row,input.expectedRevision());
        db.sql("UPDATE response SET text=:text,updated_at=now() WHERE attempt_id=:id").param("text",input.text()).param("id",id).update();
        db.sql("UPDATE attempt SET revision=revision+1 WHERE id=:id").param("id",id).update();return read(jwt,id);
    }
    @PostMapping("/attempts/{id}/submit") @Transactional
    ResponseEntity<Map<String,Object>> submit(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@RequestHeader("Idempotency-Key") UUID key,@Valid @RequestBody SubmitInput input,HttpServletRequest request){
        var result=command(jwt,key,"submit:"+id,input,()->{
            var row=owned(jwt,id,true);draft(row);revision(row,input.expectedRevision());
            String text=db.sql("SELECT text FROM response WHERE attempt_id=:id").param("id",id).query(String.class).single();
            if(text.isBlank())throw problem(422,"VALIDATION_FAILED","Write a response and save it before submitting.");
            content.current(jwt,UUID.fromString(row.get("content_id").toString()),UUID.fromString(row.get("content_version_id").toString()));
            long next=((Number)row.get("revision")).longValue()+1;
            db.sql("UPDATE attempt SET state='SUBMITTED',submitted_at=now(),revision=revision+1 WHERE id=:id").param("id",id).update();
            UUID eventId=UUID.randomUUID();
            var payload=Map.of("attemptId",id,"contentId",row.get("content_id"),"contentVersionId",row.get("content_version_id"),"contentVersion",row.get("content_version"),"skillId",row.get("skill_id"),"track",row.get("track"),"contentType",row.get("content_type"),"mode",row.get("mode"),"policyVersion",row.get("policy_version"));
            var envelope=Map.of("eventId",eventId,"type","attempt.submitted","schemaVersion",1,"occurredAt",Instant.now().toString(),"ownerId",jwt.getSubject(),"aggregateId",id,"aggregateRevision",next,"correlationId",Objects.toString(request.getAttribute("requestId"),UUID.randomUUID().toString()),"payload",payload);
            db.sql("INSERT INTO outbox_event(id,aggregate_id,event_type,envelope) VALUES(:id,:attempt,'attempt.submitted',CAST(:event AS jsonb))").param("id",eventId).param("attempt",id).param("event",json(envelope)).update();
            return Map.of("id",id,"state","SUBMITTED","revision",next,"assessmentStatus","PENDING_ASSESSMENT","eventId",eventId);
        });
        return ResponseEntity.accepted().body(result);
    }
    private Map<String,Object> owned(Jwt jwt,UUID id,boolean lock){
        return one("SELECT (to_jsonb(a)||jsonb_build_object('mode',s.mode,'policy_version',s.policy_version))::text FROM attempt a JOIN practice_session s ON s.id=a.session_id WHERE a.id=:id AND a.owner_id=:owner"+(lock?" FOR UPDATE OF a":""),Map.of("id",id,"owner",jwt.getSubject()));
    }
    private Map<String,Object> read(Jwt jwt,UUID id){
        // One consistent SELECT snapshot; no row lock or cross-service request for reads.
        return one("""
          SELECT jsonb_build_object('id',a.id,'sessionId',a.session_id,'state',a.state,'revision',a.revision,
          'contentId',a.content_id,'contentVersionId',a.content_version_id,'contentVersion',a.content_version,
          'skillId',a.skill_id,'track',a.track,'contentType',a.content_type,'content',a.content_snapshot,
          'mode',s.mode,'policyVersion',s.policy_version,'text',r.text,'startedAt',a.started_at,'submittedAt',a.submitted_at,'previousAttemptId',a.previous_attempt_id,
          'assessmentStatus',CASE WHEN a.state='SUBMITTED' THEN 'PENDING_ASSESSMENT' ELSE 'NOT_SUBMITTED' END,
          'publicationStatus',e.state,'eventId',e.id)::text
          FROM attempt a JOIN practice_session s ON s.id=a.session_id JOIN response r ON r.attempt_id=a.id
          LEFT JOIN outbox_event e ON e.aggregate_id=a.id AND e.event_type='attempt.submitted'
          WHERE a.id=:id AND a.owner_id=:owner
          """,Map.of("id",id,"owner",jwt.getSubject()));
    }
    private void draft(Map<String,Object> row){if(!row.get("state").equals("DRAFT"))throw problem(409,"PRACTICE_ATTEMPT_SUBMITTED","This attempt is submitted and read-only. Start a linked reattempt.");}
    private void revision(Map<String,Object> row,long expected){if(((Number)row.get("revision")).longValue()!=expected)throw problem(409,"PRACTICE_DRAFT_CONFLICT","A newer draft exists. Keep your unsaved text and load the latest version before deciding which text to save.");}
    private Map<String,Object> command(Jwt jwt,UUID key,String operation,Object input,Supplier<Map<String,Object>> work){
        String hash=hash(operation+":"+json(input));
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))").param("key",jwt.getSubject()+":"+key).query(Object.class).single();
        var old=rows("SELECT to_jsonb(i)::text FROM idempotency_record i WHERE owner_id=:owner AND command_key=:key",Map.of("owner",jwt.getSubject(),"key",key));
        if(!old.isEmpty()){if(!hash.equals(old.getFirst().get("fingerprint")))throw problem(409,"PRACTICE_IDEMPOTENCY_CONFLICT","The same command key was used for different data. Check the existing attempt before retrying.");return parse(json(old.getFirst().get("result")));}
        var result=work.get();db.sql("INSERT INTO idempotency_record(owner_id,command_key,fingerprint,result,http_status) VALUES(:owner,:key,:hash,CAST(:result AS jsonb),:status)").param("owner",jwt.getSubject()).param("key",key).param("hash",hash).param("result",json(result)).param("status",operation.startsWith("submit:")?202:200).update();return result;
    }
    private List<Map<String,Object>> rows(String sql,Map<String,?> parameters){return db.sql(sql).params(parameters).query(String.class).list().stream().map(this::parse).toList();}
    private Map<String,Object> one(String sql,Map<String,?> parameters){var result=rows(sql,parameters);if(result.isEmpty())throw problem(404,"RESOURCE_NOT_FOUND","Practice attempt or session unavailable.");return result.getFirst();}
    private Map<String,Object> parse(String value){return mapper.readValue(value,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});}
    private String json(Object value){return mapper.writeValueAsString(value);}
    static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}}
    private static PracticeProblem problem(int status,String code,String detail){return new PracticeProblem(HttpStatus.valueOf(status),code,detail,null);}
}
