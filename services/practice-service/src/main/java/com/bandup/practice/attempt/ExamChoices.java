package com.bandup.practice.attempt;

import com.bandup.practice.exception.PracticeProblem;
import java.util.*;
import org.springframework.http.HttpStatus;

final class ExamChoices {
  private ExamChoices() {}

  static void validateAnswers(
      tools.jackson.databind.JsonNode snapshot, Map<String, Integer> answers) {
    var questions = new HashMap<String, Integer>();
    snapshot
        .path("questions")
        .forEach(q -> questions.put(q.path("id").asString(), q.path("choices").size()));
    for (var a : answers.entrySet())
      if (a.getValue() == null
          || !questions.containsKey(a.getKey())
          || a.getValue() < 0
          || a.getValue() >= questions.get(a.getKey()))
        throw new PracticeProblem(
            HttpStatus.UNPROCESSABLE_CONTENT,
            "VALIDATION_FAILED",
            "Answer only the choices from this blueprint.",
            null);
  }
}
