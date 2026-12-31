package com.bandup.aitutor.provider;

import java.util.*;

public interface AiProvider {
  record Usage(
      Long input,
      Long output,
      Long cached,
      Long reasoning,
      String responseId,
      boolean simulated,
      String resolvedModel) {
    public Usage(
        Long input,
        Long output,
        Long cached,
        Long reasoning,
        String responseId,
        boolean simulated) {
      this(input, output, cached, reasoning, responseId, simulated, null);
    }
  }

  record Text(Feedback body, Usage usage) {}

  record Coach(CoachReply body, Usage usage) {}

  Coach coach(String instructions, String data, String model, int maxOutput);

  record Knowledge(KnowledgeOutput body, Usage usage) {}

  Knowledge generateKnowledge(String instructions, String data, String model, int maxOutput);

  record Evaluation<T>(T body, Usage usage) {}

  default <T> Evaluation<T> evaluate(
      String instructions, String data, String model, int maxOutput, Class<T> type) {
    throw new UnsupportedOperationException("Evaluation unavailable");
  }

  record Vector(List<Double> values, Usage usage) {}

  Text generate(String instructions, String data, String model, int maxOutput);

  Vector embed(String text, String model);

  default Vector embedForIndex(String text, String model) {
    return embed(text, model);
  }
}
