package com.axonivy.utils.smart.workflow.model.utils;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class TestKnownOpenAiModel {

  @ParameterizedTest
  @CsvSource({"gpt-4.1-mini, GPT_4_1_MINI", "gpt-5.1, GPT_5_1", "GPT-5.1, GPT_5_1", "gpt-6-luna, GPT_6_LUNA"})
  void find(String name, KnownOpenAiModel expected) {
    assertThat(KnownOpenAiModel.find(name)).contains(expected);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"gpt-4", "gpt-5", "o3", "gpt-5.1-2025-11-13", "gpt-6-astra", "my-model"})
  void find_unknown(String name) {
    assertThat(KnownOpenAiModel.find(name)).isEmpty();
    assertThat(KnownOpenAiModel.reasons(name)).isFalse();
  }

  @ParameterizedTest
  @CsvSource({"gpt-4o, false", "gpt-4.1-mini, false", "gpt-5.1, true", "gpt-6-luna, true"})
  void reasons(String name, boolean expected) {
    assertThat(KnownOpenAiModel.reasons(name)).isEqualTo(expected);
  }
}
