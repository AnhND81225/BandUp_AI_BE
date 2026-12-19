package com.bandup.aitutor.provider;

import java.util.*;

/** Provider DTO only. It is validated before crossing the domain boundary. */
public class Feedback {
  public String summary;
  public String reply;
  public String uncertainty;
  public String nextAction;
  public Boolean passed;
  public Optional<Double> scoreEstimate;
  public List<Criterion> criteria;
  public List<Finding> findings;
  public List<Citation> citations;

  public static class Criterion {
    public String criterion;
    public Optional<Double> score;
    public String why;
    public String how;
  }

  public static class Finding {
    public String criterion;
    public String skillId;
    public int start;
    public int end;
    public String quote;
    public String explanation;
    public String hint1;
    public String hint2;
    public Optional<String> suggestion = Optional.empty();
    public String category;
    public double confidence;
  }

  public static class Citation {
    public UUID chunkId;
    public UUID documentVersionId;
    public String quote;
  }
}
