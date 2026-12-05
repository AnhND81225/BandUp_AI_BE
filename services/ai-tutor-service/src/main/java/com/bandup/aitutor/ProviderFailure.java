package com.bandup.aitutor;

class ProviderFailure extends RuntimeException {
  final String code;
  final AiProvider.Usage usage;

  ProviderFailure(String code, AiProvider.Usage usage) {
    super(code);
    this.code = code;
    this.usage = usage;
  }
}
