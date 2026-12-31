package com.bandup.aitutor.provider;

import java.util.List;

/** The provider can propose a reply and evidence only. Scoring stays in Assessment. */
public class CoachReply {
  public enum Kind {
    ANSWER,
    INSUFFICIENT_EVIDENCE,
    PRIVACY,
    FABRICATION
  }

  public enum Language {
    EN,
    VI
  }

  public Kind kind;
  public Language language;
  public String reply;

  public static class Citation {
    public String evidenceId;
  }

  public List<Citation> citations;
}
