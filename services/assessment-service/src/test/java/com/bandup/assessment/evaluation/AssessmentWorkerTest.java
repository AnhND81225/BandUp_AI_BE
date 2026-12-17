package com.bandup.assessment.evaluation;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class AssessmentWorkerTest {
  private static final class Queue extends AssessmentWorker {
    private int attempts;
    private final int available;

    Queue(boolean enabled, int available) {
      super(null, null, "", "", "", enabled);
      this.available = available;
    }

    @Override
    boolean runOne() {
      return ++attempts <= available;
    }
  }

  @Test
  void stopsOnFirstEmptyClaim() {
    var queue = new Queue(true, 3);
    queue.tick();
    assertEquals(4, queue.attempts);
  }

  @Test
  void capsWorkEvenIfAnotherJobIsAlwaysAvailable() {
    var queue = new Queue(true, 100);
    queue.tick();
    assertEquals(16, queue.attempts);
  }

  @Test
  void disabledWorkerMakesNoClaims() {
    var queue = new Queue(false, 3);
    queue.tick();
    assertEquals(0, queue.attempts);
  }
}
