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

  // Leave the ledger outcome unknown even when a transport symptom is identifiable.
  public static String coachCode(Exception ex) {
    if (!(ex instanceof com.openai.errors.OpenAIIoException)) return safeCode(ex);
    return isTimeout(ex) ? "COACH_PROVIDER_TIMEOUT" : "COACH_PROVIDER_IO_UNKNOWN";
  }

  public static String indexCode(Exception ex) {
    if (!(ex instanceof com.openai.errors.OpenAIIoException)) return safeCode(ex);
    if (isTimeout(ex)) return "AI_EMBEDDING_TIMEOUT";
    Throwable cause = ex;
    for (int i = 0; cause != null && i < 12; i++, cause = cause.getCause()) {
      if (cause instanceof java.net.UnknownHostException) return "AI_EMBEDDING_DNS";
      if (cause instanceof javax.net.ssl.SSLException) return "AI_EMBEDDING_TLS";
      if (cause instanceof java.net.ConnectException) return "AI_EMBEDDING_CONNECT";
    }
    return "AI_EMBEDDING_IO_UNKNOWN";
  }

  private static boolean isTimeout(Exception ex) {
    Throwable cause = ex;
    for (int i = 0; cause != null && i < 12; i++, cause = cause.getCause()) {
      if (cause instanceof java.net.SocketTimeoutException
          || cause instanceof java.net.http.HttpTimeoutException
          || cause instanceof java.util.concurrent.TimeoutException
          || (cause instanceof java.io.InterruptedIOException
              && "timeout".equals(cause.getMessage()))) return true;
    }
    return false;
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
