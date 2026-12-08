package com.bandup.aitutor.speaking;

import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "SPEECH_PROVIDER", havingValue = "fake")
class LocalSpeech implements SpeechToText {
  LocalSpeech(Environment env) {
    var profiles = Set.of(env.getActiveProfiles());
    if (profiles.stream().noneMatch(p -> Set.of("test", "local-check").contains(p))
        || profiles.stream().anyMatch(p -> Set.of("prod", "production", "staging").contains(p)))
      throw new IllegalStateException("Synthetic speech provider is test-only");
  }

  public boolean configured() {
    return true;
  }

  public String model() {
    return "synthetic-speech-v1";
  }

  public Transcript transcribe(byte[] audio, double seconds) {
    String text = "Many students goes to school. Learning helps our community.";
    var words = new ArrayList<Word>();
    String[] parts = text.split(" ");
    for (int i = 0; i < parts.length; i++)
      words.add(
          new Word(
              parts[i],
              i * seconds / parts.length,
              (i + 1) * seconds / parts.length,
              i == 2 ? 0.55 : 0.97));
    return new Transcript(
        text, List.copyOf(words), 0.82, seconds, UUID.randomUUID().toString(), model(), true);
  }
}
