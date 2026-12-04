package com.bandup.practice;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
@RestController
class SubmissionController {
 private final JdbcClient db;private final tools.jackson.databind.ObjectMapper json;
 SubmissionController(JdbcClient db,tools.jackson.databind.ObjectMapper json){this.db=db;this.json=json;}
 @GetMapping("/internal/practice/attempts/{id}")
 Map<String,Object> submitted(@AuthenticationPrincipal Jwt caller,@PathVariable UUID id,@RequestParam String ownerId,@RequestParam String purpose,@RequestParam(required=false) Long revision){
  if(!Set.of("assessment-worker","ai-tutor-worker").contains(caller.getClaimAsString("azp"))||ownerId.length()>255||!Set.of("ASSESSMENT","COACH","REVISION","SPEAKING_TEXT").contains(purpose)||(!"ai-tutor-worker".equals(caller.getClaimAsString("azp"))&&!purpose.equals("ASSESSMENT")))throw new PracticeProblem(HttpStatus.FORBIDDEN,"ACCESS_DENIED","This service purpose is not authorized.",null);
  var row=db.sql("SELECT a.owner_id FROM attempt a JOIN practice_session s ON s.id=a.session_id WHERE a.id=:id AND a.owner_id=:owner AND (:submitted=false OR a.state='SUBMITTED') AND (:guided=false OR s.mode='GUIDED') AND (:revision IS NULL OR a.revision=:revision)")
   .param("id",id).param("owner",ownerId).param("submitted",Set.of("ASSESSMENT","REVISION").contains(purpose)).param("guided",!purpose.equals("ASSESSMENT")).param("revision",revision,java.sql.Types.BIGINT).query(String.class).optional();
  if(row.isEmpty())throw new PracticeProblem(HttpStatus.NOT_FOUND,"RESOURCE_NOT_FOUND","No matching authorized practice snapshot exists.",null);
  String snapshot=db.sql("""
   SELECT jsonb_build_object('id',a.id,'sessionId',a.session_id,'ownerId',a.owner_id,'state',a.state,'revision',a.revision,
    'contentId',a.content_id,'contentVersionId',a.content_version_id,'contentVersion',a.content_version,'skillId',a.skill_id,'track',a.track,'contentType',a.content_type,
    'content',a.content_snapshot,'mode',s.mode,'policyVersion',s.policy_version,'text',r.text,'submittedAt',a.submitted_at)::text
   FROM attempt a JOIN practice_session s ON s.id=a.session_id JOIN response r ON r.attempt_id=a.id WHERE a.id=:id AND a.owner_id=:owner
   """).param("id",id).param("owner",row.get()).query(String.class).single();
  return json.readValue(snapshot,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
 }
}
