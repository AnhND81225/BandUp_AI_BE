package com.bandup.aitutor.provider;

import com.bandup.aitutor.config.LocalDevelopment;
import org.springframework.context.annotation.*;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Never interpolate a secret into a Spring expression or condition diagnostic. */
class OpenAiConfigured implements Condition {
  public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
    var env = context.getEnvironment();
    String mode = env.getProperty("AI_PROVIDER", "disabled");
    if (mode.equals("auto") && !LocalDevelopment.allowed(env))
      throw new IllegalStateException("Automatic AI selection is personal-local only");
    return mode.equals("openai")
        || mode.equals("auto") && !env.getProperty("OPENAI_API_KEY", "").isBlank();
  }
}
