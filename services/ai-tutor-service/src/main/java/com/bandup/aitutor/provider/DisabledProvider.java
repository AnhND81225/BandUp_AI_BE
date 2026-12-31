package com.bandup.aitutor.provider;

import org.springframework.context.annotation.*;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.stereotype.Component;

@Component
@Conditional(DisabledProvider.Selected.class)
public class DisabledProvider implements AiProvider {
  static class Selected implements Condition {
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
      var env = context.getEnvironment();
      String mode = env.getProperty("AI_PROVIDER", "disabled");
      if (mode.equals("auto")) {
        if (!com.bandup.aitutor.config.LocalDevelopment.allowed(env))
          throw new IllegalStateException("Automatic AI selection is personal-local only");
        return env.getProperty("OPENAI_API_KEY", "").isBlank();
      }
      return mode.equals("disabled");
    }
  }

  public Coach coach(String instructions, String data, String model, int maxOutput) {
    throw new ProviderFailure("AI_PROVIDER_NOT_CONFIGURED", null);
  }

  public Text generate(String instructions, String data, String model, int maxOutput) {
    throw new ProviderFailure("AI_PROVIDER_NOT_CONFIGURED", null);
  }

  public Knowledge generateKnowledge(
      String instructions, String data, String model, int maxOutput) {
    throw new ProviderFailure("AI_PROVIDER_NOT_CONFIGURED", null);
  }

  public Vector embed(String text, String model) {
    throw new ProviderFailure("AI_PROVIDER_NOT_CONFIGURED", null);
  }
}
