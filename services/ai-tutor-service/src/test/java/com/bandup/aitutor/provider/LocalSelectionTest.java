package com.bandup.aitutor.provider;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class LocalSelectionTest {
  final ApplicationContextRunner local =
      new ApplicationContextRunner()
          .withUserConfiguration(DisabledProvider.class, OpenAiProvider.class)
          .withPropertyValues(
              "AI_PROVIDER=auto",
              "AI_PAID_CALLS_ENABLED=true",
              "BANDUP_LOCAL_DEVELOPMENT=true",
              "spring.profiles.active=local",
              "PUBLIC_ORIGIN=http://localhost:3000");

  @Test
  void blankLocalKeyRegistersAnHonestDisabledProvider() {
    local.run(context ->
        assertThat(context)
            .hasSingleBean(AiProvider.class)
            .hasSingleBean(DisabledProvider.class)
            .doesNotHaveBean(OpenAiProvider.class));
  }

  @Test
  void nonblankLocalKeySelectsOnlyTheRealAdapterWithoutCallingIt() {
    local
        .withPropertyValues("OPENAI_API_KEY=synthetic-test-only-never-real")
        .run(context ->
            assertThat(context)
                .hasSingleBean(AiProvider.class)
                .hasSingleBean(OpenAiProvider.class)
                .doesNotHaveBean(DisabledProvider.class));
  }

  @Test
  void publicOriginCannotUseAutomaticProviderMode() {
    local
        .withPropertyValues("PUBLIC_ORIGIN=https://public.example")
        .run(context -> assertThat(context).hasFailed());
  }
}
