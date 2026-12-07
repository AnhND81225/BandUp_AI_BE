package com.bandup.aitutor.provider;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "AI_PROVIDER", havingValue = "disabled", matchIfMissing = true)
public class DisabledProvider implements AiProvider {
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
