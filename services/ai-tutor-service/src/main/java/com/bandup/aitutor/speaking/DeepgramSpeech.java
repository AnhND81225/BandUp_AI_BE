package com.bandup.aitutor.speaking;

import com.bandup.aitutor.config.LocalDevelopment;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Recorded-file adapter. Fixed provider endpoint; no redirects, callback URL or automatic retry. */
@Component
@ConditionalOnExpression("'${SPEECH_PROVIDER:disabled}' != 'fake'")
class DeepgramSpeech implements SpeechToText {
  private final HttpClient http;
  private final ObjectMapper json;
  private final String key, model;
  private final URI endpoint;
  private final boolean enabled;

  @org.springframework.beans.factory.annotation.Autowired
  DeepgramSpeech(Environment env, ObjectMapper json) {
    this.json = json;
    http =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    key = env.getProperty("DEEPGRAM_API_KEY", "");
    model = env.getProperty("DEEPGRAM_MODEL", "nova-3");
    String mode = env.getProperty("SPEECH_PROVIDER", "disabled");
    if (!Set.of("disabled", "deepgram", "auto").contains(mode))
      throw new IllegalStateException("Unsupported speech provider mode");
    if (mode.equals("auto") && !LocalDevelopment.allowed(env))
      throw new IllegalStateException("Automatic provider selection is personal-local only");
    enabled = !mode.equals("disabled") && !key.isBlank();
    if (mode.equals("deepgram") && !enabled)
      throw new IllegalStateException("Deepgram runtime requires secure key injection");
    if (enabled
        && (!Boolean.parseBoolean(env.getProperty("AI_PAID_CALLS_ENABLED", "false"))
            || !LocalDevelopment.allowed(env)
                && env.getProperty("SPEECH_RELEASE_REVIEW_REF", "").isBlank()))
      throw new IllegalStateException(
          "Speech requires paid-call opt-in and a release review outside personal local development");
    if (!model.matches("nova-[23](?:-[a-z0-9-]+)?"))
      throw new IllegalStateException("Choose a reviewed Nova speech model");
    endpoint =
        URI.create(
            "https://api.deepgram.com/v1/listen?model="
                + model
                + "&language=en&punctuate=true&smart_format=false&utterances=true&mip_opt_out=true");
  }

  // Only deterministic wire tests can supply an alternate endpoint; no runtime endpoint override.
  DeepgramSpeech(HttpClient http, ObjectMapper json, URI endpoint, String key, String model) {
    this.http = http;
    this.json = json;
    this.endpoint = endpoint;
    this.key = key;
    this.model = model;
    enabled = true;
  }

  @Override
  public boolean configured() {
    return enabled;
  }

  @Override
  public String model() {
    return model;
  }

  @Override
  public Transcript transcribe(byte[] audio, double expectedSeconds) {
    if (!enabled) throw new Failure("SPEECH_NOT_CONFIGURED", false, true);
    try {
      var response =
          http.send(
              HttpRequest.newBuilder(endpoint)
                  .timeout(Duration.ofSeconds(45))
                  .header("Authorization", "Token " + key)
                  .header("Content-Type", "audio/wav")
                  .POST(HttpRequest.BodyPublishers.ofByteArray(audio))
                  .build(),
              HttpResponse.BodyHandlers.ofInputStream());
      try (var body = response.body()) {
        if (response.statusCode() != 200) {
          int status = response.statusCode();
          throw new Failure(
              status == 429
                  ? "AI_PROVIDER_RATE_LIMITED"
                  : status >= 500 ? "AI_PROVIDER_UNAVAILABLE" : "AI_PROVIDER_REJECTED",
              !(status >= 400 && status < 500),
              status >= 400 && status < 500);
        }
        byte[] bytes = body.readNBytes(2_000_001);
        if (bytes.length > 2_000_000) throw new Failure("SPEECH_OUTPUT_INVALID", true, false);
        return parse(new String(bytes, StandardCharsets.UTF_8), expectedSeconds);
      }
    } catch (Failure ex) {
      throw ex;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new Failure("AI_CALL_OUTCOME_UNKNOWN", true, false);
    } catch (java.io.IOException ex) {
      throw new Failure("AI_CALL_OUTCOME_UNKNOWN", true, false);
    }
  }

  Transcript parse(String body, double expectedSeconds) {
    try {
      var value = json.readTree(body);
      var alternative = value.path("results").path("channels").path(0).path("alternatives").path(0);
      double duration = value.path("metadata").path("duration").asDouble(-1);
      double confidence = alternative.path("confidence").asDouble(-1);
      String transcript = alternative.path("transcript").asString("");
      String request =
          UUID.fromString(value.path("metadata").path("request_id").asString()).toString();
      if (!Double.isFinite(duration)
          || duration <= 0
          || duration > 180.5
          || Math.abs(duration - expectedSeconds) > 1
          || !validConfidence(confidence)
          || transcript.length() > 10000) throw new IllegalArgumentException();
      var words = new ArrayList<Word>();
      double last = -1;
      for (var word : alternative.path("words")) {
        String text = word.path("word").asString("");
        double start = word.path("start").asDouble(-1),
            end = word.path("end").asDouble(-1),
            c = word.path("confidence").asDouble(-1);
        if (words.size() >= 3000
            || text.isBlank()
            || text.length() > 200
            || !Double.isFinite(start)
            || !Double.isFinite(end)
            || start < 0
            || start < last
            || end < start
            || end > duration + 0.25
            || !validConfidence(c)) throw new IllegalArgumentException();
        words.add(new Word(text, start, end, c));
        last = start;
      }
      if (!transcript.isBlank() && words.isEmpty()) throw new IllegalArgumentException();
      String resolved = null;
      String modelId = value.path("metadata").path("models").path(0).asString("");
      if (!modelId.isBlank()) {
        modelId = UUID.fromString(modelId).toString();
        String version =
            value.path("metadata").path("model_info").path(modelId).path("version").asString("");
        if (!version.matches("[A-Za-z0-9_.-]{0,60}")) throw new IllegalArgumentException();
        resolved = modelId + (version.isBlank() ? "" : "@" + version);
      }
      return new Transcript(
          transcript, List.copyOf(words), confidence, duration, request, resolved, false);
    } catch (RuntimeException ex) {
      throw new Failure("SPEECH_OUTPUT_INVALID", true, false);
    }
  }

  private boolean validConfidence(double value) {
    return Double.isFinite(value) && value >= 0 && value <= 1;
  }
}
