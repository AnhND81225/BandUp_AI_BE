package com.bandup.assessment;
import java.util.*;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
@Component
class AssessmentWorker {
 private final boolean enabled;private final AssessmentStore s;private final ServiceHttp http;private final String practice,ai;
 AssessmentWorker(AssessmentStore s,ServiceHttp http,@Value("${PRACTICE_URL:http://practice-service:8083}") String practice,@Value("${AI_TUTOR_URL:http://ai-tutor-service:8086}") String ai,@Value("${bandup.assessment.enabled:true}") boolean enabled){this.enabled=enabled;this.s=s;this.http=http;this.practice=practice;this.ai=ai;}
 @Scheduled(fixedDelayString="${bandup.assessment.delay-ms:1000}") void tick(){if(!enabled)return;try{runOne();}catch(org.springframework.dao.DataAccessException ex){org.slf4j.LoggerFactory.getLogger(AssessmentWorker.class).warn("Assessment storage unavailable: type={}",ex.getClass().getSimpleName());}}
 boolean runOne(){
  UUID lease=UUID.randomUUID();var job=s.tx.execute(status->{
   var rows=s.rows("SELECT (to_jsonb(j)||jsonb_build_object('owner_id',e.owner_id,'attempt_id',e.attempt_id,'submitted_revision',e.submitted_revision,'rubric_version',e.rubric_version))::text FROM assessment_job j JOIN evaluation e ON e.id=j.evaluation_id WHERE ((j.state IN ('QUEUED','WAITING','CANCEL_REQUESTED') AND j.next_attempt_at<=now() AND (j.lease_until IS NULL OR j.lease_until<now())) OR (j.state='RUNNING' AND j.lease_until<now())) ORDER BY j.created_at LIMIT 1 FOR UPDATE OF j SKIP LOCKED",Map.of());if(rows.isEmpty())return null;var j=rows.getFirst();
   s.db.sql("UPDATE assessment_job SET state=CASE WHEN cancel_requested THEN 'CANCEL_REQUESTED' ELSE 'RUNNING' END,lease_id=:lease,lease_until=now()+interval '60 seconds',version=version+1 WHERE id=:id").param("lease",lease).param("id",UUID.fromString(j.get("id").toString())).update();
   s.db.sql("UPDATE evaluation SET status='RUNNING' WHERE id=:id AND status IN ('QUEUED','RUNNING')").param("id",UUID.fromString(j.get("evaluation_id").toString())).update();return j;
  });if(job==null)return false;
  UUID id=UUID.fromString(job.get("id").toString()),evaluation=UUID.fromString(job.get("evaluation_id").toString());
  try{
   String owner=job.get("owner_id").toString(),attempt=job.get("attempt_id").toString();
   var snapshot=http.get(practice+"/internal/practice/attempts/"+attempt+"?purpose=ASSESSMENT&ownerId="+ServiceHttp.encode(owner)+"&revision="+job.get("submitted_revision"));
   if(!owner.equals(snapshot.get("ownerId"))||!attempt.equals(snapshot.get("id"))||!snapshot.get("state").equals("SUBMITTED"))throw new IllegalStateException("ASSESSMENT_SNAPSHOT_MISMATCH");
   if(job.get("ai_job_id")==null){
    var accepted=http.call("POST",ai+"/internal/ai/evaluations",Map.of("id",id,"ownerId",owner,"attemptId",attempt,"submittedRevision",job.get("submitted_revision"),"rubricVersion",job.get("rubric_version")));
    if(!id.toString().equals(accepted.get("id")))throw new IllegalStateException("AI_JOB_MISMATCH");
    s.db.sql("UPDATE assessment_job SET ai_job_id=:ai WHERE id=:id AND lease_id=:lease").param("ai",id).param("id",id).param("lease",lease).update();
   }
   if(Boolean.TRUE.equals(s.db.sql("SELECT cancel_requested FROM assessment_job WHERE id=:id").param("id",id).query(Boolean.class).single()))http.call("POST",ai+"/internal/ai/jobs/"+id+"/cancel",Map.of("reason","Assessment owner cancellation"));
   var result=http.get(ai+"/internal/ai/jobs/"+id);String state=result.get("state").toString();
   if(!owner.equals(result.get("ownerId"))||!attempt.equals(result.get("attemptId")))throw new IllegalStateException("AI_JOB_MISMATCH");
   if(Set.of("QUEUED","RUNNING","CANCEL_REQUESTED").contains(state)){waitFor(id,lease);return true;}
   if(state.equals("COMPLETED")){
    var feedback=s.json.valueToTree(result.get("result"));validate(feedback,snapshot,job.get("rubric_version").toString());
    s.tx.executeWithoutResult(status->{if(!ownsLease(id,lease))return;
     for(var finding:feedback.path("findings"))s.db.sql("INSERT INTO finding(id,evaluation_id,body) VALUES(:id,:evaluation,CAST(:body AS jsonb))").param("id",UUID.fromString(finding.path("id").asString())).param("evaluation",evaluation).param("body",finding.toString()).update();
     s.db.sql("UPDATE evaluation SET status='COMPLETED',feedback=CAST(:feedback AS jsonb),evaluated_at=now(),error_code=NULL WHERE id=:id").param("feedback",feedback.toString()).param("id",evaluation).update();
     s.db.sql("UPDATE assessment_job SET state='COMPLETED',lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id").param("id",id).update();event(job,"assessment.completed","COMPLETED");
    });
   }else finish(job,id,lease,state.equals("CANCELLED")?"CANCELLED":state.equals("REVIEW_NEEDED")?"REVIEW_NEEDED":"FAILED",Objects.toString(result.get("errorCode"),"AI_JOB_FAILED"));
  }catch(Exception ex){
   String code=ex instanceof DomainProblem p?p.code:"ASSESSMENT_RESULT_INVALID";
   boolean transientFailure=ex instanceof DomainProblem p&&(p.getStatusCode().value()==503||p.getStatusCode().value()==504||p.getStatusCode().value()==429);
   if(transientFailure&&((Number)job.get("attempts")).intValue()<2){s.db.sql("UPDATE assessment_job SET state=CASE WHEN cancel_requested THEN 'CANCEL_REQUESTED' ELSE 'WAITING' END,attempts=attempts+1,next_attempt_at=now()+interval '5 seconds',lease_id=NULL,lease_until=NULL,error_code=:code WHERE id=:id AND lease_id=:lease").param("code",code).param("id",id).param("lease",lease).update();}
   else finish(job,id,lease,code.equals("ASSESSMENT_RESULT_INVALID")?"REVIEW_NEEDED":"FAILED",code);
   org.slf4j.LoggerFactory.getLogger(AssessmentWorker.class).warn("Assessment job retained: code={}, type={}",code,ex.getClass().getSimpleName());
  }
  return true;
 }
 private void waitFor(UUID id,UUID lease){s.db.sql("UPDATE assessment_job SET state=CASE WHEN cancel_requested THEN 'CANCEL_REQUESTED' ELSE 'WAITING' END,next_attempt_at=now()+interval '2 seconds',lease_id=NULL,lease_until=NULL WHERE id=:id AND lease_id=:lease").param("id",id).param("lease",lease).update();}
 private boolean ownsLease(UUID id,UUID lease){return s.db.sql("SELECT id FROM assessment_job WHERE id=:id AND lease_id=:lease FOR UPDATE").param("id",id).param("lease",lease).query(UUID.class).optional().isPresent();}
 private void finish(Map<String,Object> job,UUID id,UUID lease,String state,String code){s.tx.executeWithoutResult(tx->{if(!ownsLease(id,lease))return;s.db.sql("UPDATE assessment_job SET state=:state,error_code=:code,lease_id=NULL,lease_until=NULL,version=version+1 WHERE id=:id").param("state",state).param("code",code).param("id",id).update();s.db.sql("UPDATE evaluation SET status=:state,error_code=:code,evaluated_at=now() WHERE id=:id").param("state",state).param("code",code).param("id",UUID.fromString(job.get("evaluation_id").toString())).update();event(job,"assessment.failed",state);});}
 private void event(Map<String,Object> job,String type,String status){UUID id=UUID.randomUUID();var e=s.one("SELECT to_jsonb(e)::text FROM evaluation e WHERE id=:id",Map.of("id",UUID.fromString(job.get("evaluation_id").toString())));var body=Map.of("eventId",id,"type",type,"schemaVersion",1,"occurredAt",Instant.now().toString(),"ownerId",e.get("owner_id"),"aggregateId",e.get("id"),"aggregateRevision",e.get("revision"),"correlationId",job.get("id"),"payload",Map.of("evaluationId",e.get("id"),"attemptId",e.get("attempt_id"),"evaluationRevision",e.get("revision"),"submittedRevision",e.get("submitted_revision"),"status",status,"scorerVersion",e.get("scorer_version"),"rubricVersion",e.get("rubric_version")));s.db.sql("INSERT INTO outbox_event(id,aggregate_id,event_type,envelope) VALUES(:id,:evaluation,:type,CAST(:body AS jsonb)) ON CONFLICT(aggregate_id,event_type) DO NOTHING").param("id",id).param("evaluation",UUID.fromString(e.get("id").toString())).param("type",type).param("body",s.json(body)).update();}
 static void validate(tools.jackson.databind.JsonNode result,Map<String,Object> snapshot,String rubric){
  if(!result.path("groundingStatus").asString().equals("GROUNDED")||result.path("summary").asString("").isBlank()||result.path("citations").isEmpty()||result.path("criteria").size()!=4)throw new IllegalArgumentException("ASSESSMENT_RESULT_INVALID");
  String essay=snapshot.get("text").toString();Set<String> expected=new HashSet<>(List.of(rubric.equals("writing-task1-v1")?"TASK_ACHIEVEMENT":"TASK_RESPONSE","COHERENCE_COHESION","LEXICAL_RESOURCE","GRAMMATICAL_RANGE_ACCURACY"));
  for(var c:result.path("criteria")){if(!expected.remove(c.path("criterion").asString())||c.path("why").asString("").isBlank()||c.path("how").asString("").isBlank())throw new IllegalArgumentException("ASSESSMENT_RESULT_INVALID");band(c.get("score"));}band(result.get("scoreEstimate"));
  var ids=new HashSet<UUID>();for(var f:result.path("findings")){int start=f.path("start").asInt(-1),end=f.path("end").asInt(-1);if(!ids.add(UUID.fromString(f.path("id").asString()))||start<0||end<=start||end>essay.length()||!essay.substring(start,end).equals(f.path("quote").asString()))throw new IllegalArgumentException("ASSESSMENT_EVIDENCE_INVALID");}
 }
 static void band(tools.jackson.databind.JsonNode value){if(value==null||value.isNull())return;double band=value.asDouble(Double.NaN);if(!Double.isFinite(band)||band<0||band>9||band*2!=Math.rint(band*2))throw new IllegalArgumentException("ASSESSMENT_SCORE_INVALID");}
}
