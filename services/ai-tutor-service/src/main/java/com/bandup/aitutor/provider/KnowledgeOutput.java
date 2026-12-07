package com.bandup.aitutor.provider;

import java.util.*;

/** Structured reusable knowledge draft, never an automatically calibrated/scored task. */
public class KnowledgeOutput {
  public List<Section> sections;
  public String question;
  public List<String> choices;
  public Integer answer;
  public String explanation;

  public static class Section {
    public String section;
    public String text;
    public UUID chunkId;
    public UUID documentVersionId;
    public String quote;
  }
}
