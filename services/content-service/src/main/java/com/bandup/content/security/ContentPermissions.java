package com.bandup.content.security;

/** Shared method-security expressions; role and permission checks remain conjunctive. */
public final class ContentPermissions {
  private ContentPermissions() {}

  public static final String AUTHOR =
      "hasRole('CONTENT_AUTHOR') and hasAuthority('PERM_KNOWLEDGE_AUTHOR')";
  public static final String REVIEWER =
      "hasRole('CONTENT_REVIEWER') and hasAuthority('PERM_KNOWLEDGE_REVIEWER')";
  public static final String PUBLISHER = "hasAuthority('PERM_KNOWLEDGE_PUBLISHER')";
  public static final String OWNER = "hasAuthority('PERM_ADMIN')";
  public static final String EDITORS = AUTHOR + " or " + REVIEWER + " or " + PUBLISHER;
}
