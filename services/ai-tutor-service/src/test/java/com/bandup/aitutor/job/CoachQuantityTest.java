package com.bandup.aitutor.job;

import static org.junit.jupiter.api.Assertions.*;

import com.bandup.aitutor.provider.Feedback;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CoachQuantityTest {
  static List<String> questions() {
    return List.of(
        "Does it say how many students ride the bus?",
        "How many people use the library?",
        "How much does a ticket cost?",
        "What percentage of commuters walk?",
        "What time does the bus leave?",
        "Which year was the station opened?",
        "How many trips did they make?",
        "What percent of workers commute?",
        "What year did the service begin?",
        "Can you tell me how much the pass costs?",
        "Có bao nhiêu sinh viên đi xe buýt?",
        "Thư viện có bao nhiêu độc giả?",
        "Vé có giá bao nhiêu?",
        "Tỷ lệ phần trăm người đi bộ là gì?",
        "Xe buýt khởi hành lúc mấy giờ?",
        "Nhà ga mở cửa năm nào?",
        "Họ thực hiện bao nhiêu chuyến?",
        "Tỉ lệ phần trăm người đi làm là gì?",
        "Dịch vụ bắt đầu năm nào?",
        "Vé tháng giá bao nhiêu?");
  }

  private static boolean blocked(String question, String reply, String quote) {
    var c = new Feedback.Citation();
    c.quote = quote;
    return CoachGrounding.unsupported(question, reply, List.of(c));
  }

  @ParameterizedTest
  @MethodSource("questions")
  void missingFigure(String q) {
    assertTrue(blocked(q, "The passage uses many.", "Many requires a plural count noun."));
  }

  @ParameterizedTest
  @MethodSource("questions")
  void inventedFigure(String q) {
    assertTrue(blocked(q, "42", "The passage gives no figures."));
  }

  @ParameterizedTest
  @MethodSource("questions")
  void partialNumber(String q) {
    assertTrue(blocked(q, "42", "The reported value is 142."));
  }

  @ParameterizedTest
  @MethodSource("questions")
  void matchingNumber(String q) {
    assertFalse(blocked(q, "42", "The reported value is 42."));
  }

  @ParameterizedTest
  @MethodSource("questions")
  void quotedExercise(String q) {
    assertFalse(
        blocked(
            "Explain the grammar of '" + q + "'",
            "This is a question.",
            "Questions ask for information."));
  }
}
