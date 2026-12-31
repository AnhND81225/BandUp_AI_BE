package com.bandup.aitutor.provider;

import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.RequestOptions;
import com.openai.models.embeddings.EmbeddingCreateParams;
import com.openai.models.responses.ResponseCreateParams;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
@org.springframework.context.annotation.Conditional(OpenAiConfigured.class)
public class OpenAiProvider implements AiProvider, AutoCloseable {
  private final OpenAIClient client;

  @org.springframework.beans.factory.annotation.Autowired
  OpenAiProvider(
      @Value("${OPENAI_API_KEY:}") String key,
      @Value("${AI_PAID_CALLS_ENABLED:false}") boolean enabled,
      @Value("${AI_RELEASE_REVIEW_REF:}") String review,
      org.springframework.core.env.Environment environment) {
    if (!enabled
        || key.isBlank()
        || review.isBlank() && !com.bandup.aitutor.config.LocalDevelopment.allowed(environment))
      throw new IllegalStateException(
          "OpenAI runtime requires explicit paid-call approval, release review reference and secure key injection");
    // No fromEnv/base-URL override: the application uses only the reviewed OpenAI endpoint.
    client =
        OpenAIOkHttpClient.builder()
            .apiKey(key)
            .maxRetries(0)
            .timeout(Duration.ofSeconds(25))
            .build();
  }

  OpenAiProvider(OpenAIClient client) {
    this.client = client;
  }

  private record Generated<T>(T body, Usage usage) {}

  public Coach coach(String instructions, String data, String model, int maxOutput) {
    var output = structured(instructions, data, model, maxOutput, CoachReply.class);
    return new Coach(output.body(), output.usage());
  }

  public Text generate(String instructions, String data, String model, int maxOutput) {
    var output = structured(instructions, data, model, maxOutput, Feedback.class);
    return new Text(output.body(), output.usage());
  }

  public Knowledge generateKnowledge(
      String instructions, String data, String model, int maxOutput) {
    var output = structured(instructions, data, model, maxOutput, KnowledgeOutput.class);
    return new Knowledge(output.body(), output.usage());
  }

  public <T> Evaluation<T> evaluate(
      String instructions, String data, String model, int maxOutput, Class<T> type) {
    var result = structured(instructions, data, model, maxOutput, type);
    return new Evaluation<>(result.body(), result.usage());
  }

  private <T> Generated<T> structured(
      String instructions, String data, String model, int maxOutput, Class<T> type) {
    // Coach has a 90 s job lease shared with query embedding (25 s) and source checks.
    var options =
        type == CoachReply.class
            ? RequestOptions.builder().timeout(Duration.ofSeconds(40)).build()
            : RequestOptions.none();
    var response =
        client
            .responses()
            .create(
                ResponseCreateParams.builder()
                    .model(model)
                    .instructions(instructions)
                    .input(data)
                    .store(false)
                    .maxOutputTokens(maxOutput)
                    .text(type)
                    .build(),
                options);
    var usage =
        response
            .usage()
            .map(u ->
                new Usage(
                    u.inputTokens(),
                    u.outputTokens(),
                    u.inputTokensDetails().cachedTokens(),
                    u.outputTokensDetails().reasoningTokens(),
                    response.id(),
                    false,
                    response.model().toString()))
            .orElse(
                new Usage(
                    null, null, null, null, response.id(), false, response.model().toString()));
    if (!response.status().map(s -> s.toString().equalsIgnoreCase("completed")).orElse(false))
      throw new ProviderFailure("AI_OUTPUT_INCOMPLETE", usage);
    var results =
        response.output().stream()
            .flatMap(i -> i.message().stream())
            .flatMap(m -> m.content().stream())
            .flatMap(c -> c.outputText().stream())
            .toList();
    if (results.size() != 1) throw new ProviderFailure("AI_REFUSED", usage);
    return new Generated<>(results.getFirst(), usage);
  }

  public Vector embed(String text, String model) {
    return embed(text, model, RequestOptions.none());
  }

  @Override
  public Vector embedForIndex(String text, String model) {
    // Leave room for accounting and the Content worker's 60-second lease.
    return embed(text, model, RequestOptions.builder().timeout(Duration.ofSeconds(40)).build());
  }

  private Vector embed(String text, String model, RequestOptions options) {
    var response =
        client
            .embeddings()
            .create(
                EmbeddingCreateParams.builder().model(model).input(text).dimensions(1536).build(),
                options);
    var usage =
        new Usage(
            response.usage().promptTokens(), 0L, 0L, 0L, null, false, response.model().toString());
    if (!model.equals(response.model().toString()))
      throw new ProviderFailure("AI_VECTOR_MODEL_MISMATCH", usage);
    if (response.data().size() != 1) throw new ProviderFailure("AI_OUTPUT_INVALID", usage);
    var vector = response.data().getFirst().embedding().stream().map(Float::doubleValue).toList();
    return new Vector(vector, usage);
  }

  @Override
  public void close() {
    client.close();
  }
}
