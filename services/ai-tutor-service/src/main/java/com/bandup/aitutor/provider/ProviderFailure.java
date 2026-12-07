package com.bandup.aitutor.provider;

import com.bandup.aitutor.exception.DomainProblem;

public class ProviderFailure extends RuntimeException {
  public final String code;
  public final AiProvider.Usage usage;

  public ProviderFailure(String code, AiProvider.Usage usage) {
    super(code);
    this.code = code;
    this.usage = usage;
  }

  public static String safeCode(Exception ex) {
    if (ex instanceof ProviderFailure failure) return failure.code;
    if (ex instanceof DomainProblem p) return p.code;
    if (ex instanceof com.openai.errors.RateLimitException) return "AI_PROVIDER_RATE_LIMITED";
    if (ex instanceof com.openai.errors.OpenAIServiceException service)
      return service.statusCode() >= 500 ? "AI_PROVIDER_UNAVAILABLE" : "AI_PROVIDER_REJECTED";
    if (ex instanceof com.openai.errors.OpenAIIoException) return "AI_CALL_OUTCOME_UNKNOWN";
    return "AI_OUTPUT_INVALID";
  }
}
