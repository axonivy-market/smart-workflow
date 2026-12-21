package com.axonivy.utils.smart.workflow.model.openai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver.Message;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.test.log.LoggerAccess;
import dev.langchain4j.model.openai.OpenAiResponsesChatRequestParameters;

@IvyTest
class TestOpenAiReasoningEffort {

  @RegisterExtension
  LoggerAccess log = new LoggerAccess();

  private final OpenAiReasoningEffortResolver resolver = new OpenAiReasoningEffortResolver();

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
      "gpt-5.1, LOW", "gpt-5.1, MEDIUM", "gpt-5.1, HIGH",
      "gpt-6-luna, LOW", "gpt-6-luna, MEDIUM", "gpt-6-luna, HIGH",
      "gpt-6.3-astra, LOW", "gpt-6.3-astra, MEDIUM", "gpt-6.3-astra, HIGH"})
  void sentAsIs(String model, ReasoningEffort effort) {
    assertThat(resolver.resolve(model, effort)).contains(effort.getText());
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-5.1", "gpt-5.1-2025-11-13", "gpt-5.2", "gpt-5.4", "gpt-5.5", "gpt-5.6-sol",
      "gpt-5.6-terra", "gpt-5.6-luna", "gpt-6-sol", "gpt-6-luna", "gpt-6.1-terra"})
  void none_sentAsIs(String model) {
    assertThat(resolver.resolve(model, ReasoningEffort.NONE)).contains("none");
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-6-astra", "gpt-6.1-sol", "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.3-astra"})
  void none_fallback(String model) {
    assertThat(resolver.resolve(model, ReasoningEffort.NONE)).contains("low");
    assertThat(log.warnings()).containsExactly(Message.FALLBACK.formatted(model, ReasoningEffort.NONE, "low"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-5", "gpt-5-mini", "gpt-5-nano", "gpt-5-pro", "o1", "o3", "o3-mini", "o4-mini",
      "gpt-3.5-turbo", "gpt-4", "gpt-4-turbo", "gpt-4.1-nano"})
  void shutDown_unknown(String model) {
    assertThat(resolver.isKnownReasoningModel(model)).isFalse();
    assertThat(resolver.isKnownNonReasoningModel(model)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-4o", "gpt-4o-mini", "gpt-4.1", "gpt-4.1-mini-2025-04-14"})
  void noReasoning(String model) {
    for (var effort : ReasoningEffort.values()) {
      assertThat(resolver.resolve(model, effort)).as(effort.name()).isEmpty();
    }
    assertThat(log.warnings()).containsExactlyElementsOf(
        Stream.of(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH)
            .map(effort -> Message.UNSUPPORTED.formatted(effort, "model '" + model + "'"))
            .toList());
  }

  @ParameterizedTest(name = "{0} {1} -> {2}")
  @CsvSource({"gpt-7, NONE, low", "gpt-7, HIGH, high", "gpt-5, NONE, low"})
  void unknownModel_likeLatestModels(String model, ReasoningEffort effort, String expected) {
    assertThat(resolver.resolve(model, effort)).contains(expected);
    assertThat(log.warnings())
        .containsExactly(Message.UNKNOWN_MODEL.formatted(model, effort, expected.toUpperCase()));
  }

  @Test
  void notSet() {
    assertThat(resolver.resolve("gpt-5.5", null)).isEmpty();
    assertThat(resolver.resolve("unknown", null)).isEmpty();
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-5.1", "gpt-4.1", "unknown"})
  void disabled(String model, AppFixture fixture) {
    fixture.var(ReasoningEffortResolver.ENABLED, "false");
    for (var effort : ReasoningEffort.values()) {
      assertThat(resolver.resolve(model, effort)).as(effort.name()).isEmpty();
    }
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void request_effort() {
    var request = request("gpt-5.1", ReasoningEffort.LOW);
    assertThat(request.reasoningEffort()).isEqualTo("low");
    assertThat(request.temperature()).isNull();
    assertThat(request.maxOutputTokens()).isEqualTo(512);
    assertThat(request.include())
        .as("the reasoning is passed back encrypted, as OpenAI stores nothing")
        .containsExactly("reasoning.encrypted_content");
    assertThat(request.store()).isFalse();
  }

  @Test
  void request_none() {
    var request = request("gpt-5.1", ReasoningEffort.NONE);
    assertThat(request.reasoningEffort()).isEqualTo("none");
    assertThat(request.temperature()).isEqualTo(0.5);
    assertThat(request.maxOutputTokens()).isEqualTo(512);
  }

  @Test
  void request_notSet() {
    var request = request("gpt-5.1", null);
    assertThat(request.reasoningEffort()).isNull();
    assertThat(request.temperature()).isNull();
    assertThat(request.maxOutputTokens()).isEqualTo(512);
  }

  @ParameterizedTest
  @EnumSource(ReasoningEffort.class)
  void request_noReasoning(ReasoningEffort effort) {
    var request = request("gpt-4.1-mini", effort);
    assertThat(request).isEqualTo(request("gpt-4.1-mini", null));
    assertThat(request.reasoningEffort()).isNull();
    assertThat(request.temperature()).isEqualTo(0.5);
    assertThat(request.maxOutputTokens()).isEqualTo(512);
    assertThat(request.include())
        .as("models without reasoning reject encrypted reasoning")
        .isEmpty();
  }

  @Test
  void request_unknownModel() {
    var request = request("gpt-7", ReasoningEffort.NONE);
    assertThat(request.reasoningEffort()).isEqualTo("low");
    assertThat(request.temperature()).isNull();
    assertThat(request.maxOutputTokens()).isEqualTo(512);
    assertThat(request.include()).containsExactly("reasoning.encrypted_content");
  }

  @Test
  void request_disabled(AppFixture fixture) {
    fixture.var(ReasoningEffortResolver.ENABLED, "false");
    var request = request("gpt-5.1", ReasoningEffort.NONE);
    assertThat(request).isEqualTo(request("gpt-5.1", null));
    assertThat(request.reasoningEffort()).isNull();
  }

  private static OpenAiResponsesChatRequestParameters request(String model, ReasoningEffort effort) {
    return (OpenAiResponsesChatRequestParameters) OpenAiServiceConnector.buildOpenAiModel(ModelOptions.builder()
        .modelName(model)
        .temperature(0.5)
        .maxOutputTokens(512)
        .reasoningEffort(effort)
        .build())
        .build()
        .defaultRequestParameters();
  }
}
