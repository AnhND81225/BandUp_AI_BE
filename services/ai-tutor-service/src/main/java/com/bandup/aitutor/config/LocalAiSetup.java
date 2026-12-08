package com.bandup.aitutor.config;

import com.bandup.aitutor.persistence.AiStore;
import java.util.*;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Owner-requested personal-local defaults only; never edits an existing reviewed policy. */
@Component
class LocalAiSetup implements ApplicationRunner {
  private final Environment env;
  private final AiStore s;

  LocalAiSetup(Environment env, AiStore s) {
    this.env = env;
    this.s = s;
  }

  public void run(ApplicationArguments args) {
    if (!LocalDevelopment.allowed(env)) return;
    s.tx.executeWithoutResult(status -> {
      s.db.sql("SELECT pg_advisory_xact_lock(51005001)").query(Object.class).single();
      int changed =
          s.db
              .sql(
                  "UPDATE ai_quota_policy SET enabled=true,max_requests=100,max_tokens=1000000,max_input_tokens=32000,max_output_tokens=2048,max_concurrent=2,version=1,effective_at=now() WHERE scope='GLOBAL' AND scope_key='*' AND version=0 AND enabled=false AND max_requests=0 AND max_tokens=0")
              .update();
      int created =
          s.db
              .sql(
                  "INSERT INTO ai_quota_policy(id,scope,scope_key,enabled,max_requests,max_tokens,max_input_tokens,max_output_tokens,max_concurrent,version) VALUES(:id,'PLAN','DEFAULT',true,30,200000,32000,2048,1,1) ON CONFLICT(scope,scope_key) DO NOTHING")
              .param("id", UUID.randomUUID())
              .update();
      if (changed + created > 0)
        s.audit(
            "system:personal-local",
            "LOCAL_POLICY_BOOTSTRAP",
            "DEFAULT",
            "Owner-requested bounded local setup; no production, corpus or grading approval",
            Map.of("requests", 30, "tokens", 200000, "audioSeconds", 900));
    });
  }
}
