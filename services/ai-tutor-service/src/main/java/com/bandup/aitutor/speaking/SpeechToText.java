package com.bandup.aitutor.speaking;

import java.util.List;

public interface SpeechToText {
  record Word(String text, double start, double end, double confidence) {}

  record Transcript(
      String transcript,
      List<Word> words,
      double confidence,
      double durationSeconds,
      String requestId,
      String resolvedModel,
      boolean simulated) {}

  boolean configured();

  String model();

  Transcript transcribe(byte[] audio, double expectedSeconds);

  class Failure extends RuntimeException {
    final String code;
    final boolean unknownOutcome;
    final boolean rejected;

    Failure(String code, boolean unknownOutcome, boolean rejected) {
      super(code);
      this.code = code;
      this.unknownOutcome = unknownOutcome;
      this.rejected = rejected;
    }
  }
}
