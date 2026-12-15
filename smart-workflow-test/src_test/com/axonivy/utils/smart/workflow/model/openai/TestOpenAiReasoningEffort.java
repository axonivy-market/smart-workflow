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

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.test.log.LoggerAccess;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;

@IvyTest
class TestOpenAiReasoningEffort {

  @RegisterExtension
  LoggerAccess log = new LoggerAccess();

  private final OpenAiReasoningEffortResolver resolver = new OpenAiReasoningEffortResolver();

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
      "gpt-5, LOW", "gpt-5, MEDIUM", "gpt-5, HIGH",
      "gpt-5.1, LOW", "gpt-5.1, MEDIUM", "gpt-5.1, HIGH",
      "o3, LOW", "o3, MEDIUM", "o3, HIGH",
      "gpt-5-pro, HIGH"})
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

  @ParameterizedTest(name = "{0} {1} -> {2}")
  @CsvSource({
      "gpt-5, NONE, minimal", "gpt-5-2025-08-07, NONE, minimal", "gpt-5-mini, NONE, minimal",
      "gpt-5-nano, NONE, minimal",
      "o3, NONE, low", "o4-mini, NONE, low",
      "gpt-5-pro, NONE, high", "gpt-5-pro, LOW, high", "gpt-5-pro, MEDIUM, high"})
  void fallback(String model, ReasoningEffort effort, String expected) {
    assertThat(resolver.resolve(model, effort)).contains(expected);
    assertThat(log.warnings()).containsExactly(
        "Model '" + model + "' does not support reasoning effort " + effort + ". Using " + expected + " instead.");
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-3.5-turbo", "gpt-4", "gpt-4o", "gpt-4o-mini", "gpt-4.1", "gpt-4.1-mini-2025-04-14"})
  void noReasoning(String model) {
    for (var effort : ReasoningEffort.values()) {
      assertThat(resolver.resolve(model, effort)).as(effort.name()).isEmpty();
    }
    assertThat(log.warnings()).containsExactlyElementsOf(
        Stream.of(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH)
            .map(effort -> "Ignoring reasoning effort " + effort + ", because it is not supported for model '"
                + model + "'.")
            .toList());
  }

  @ParameterizedTest(name = "{0} {1} -> {2}")
  @CsvSource({
      "gpt-6-astra, NONE, low", "gpt-6-astra, LOW, low", "gpt-6-astra, MEDIUM, medium", "gpt-6-astra, HIGH, high",
      "gpt-6.1-sol, NONE, low", "gpt-6.2-sol, HIGH, high",
      "gpt-7-xyz, NONE, low", "gpt-7-xyz, MEDIUM, medium",
      "unknown, NONE, low", "unknown, HIGH, high"})
  void unknownModel_likeLatestModels(String model, ReasoningEffort effort, String expected) {
    assertThat(resolver.resolve(model, effort)).contains(expected);
    assertThat(log.warnings()).containsExactly("Model '" + model + "' is unknown. Reasoning effort " + effort
        + " is sent as " + expected.toUpperCase() + ", like for the latest known models.");
  }

  @Test
  void notSet() {
    assertThat(resolver.resolve("gpt-5", null)).isEmpty();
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
    assertThat(request.maxOutputTokens()).isNull();
    assertThat(request.maxCompletionTokens()).isEqualTo(512);
  }

  @Test
  void request_none() {
    var request = request("gpt-5.1", ReasoningEffort.NONE);
    assertThat(request.reasoningEffort()).isEqualTo("none");
    assertThat(request.temperature()).isEqualTo(1.0);
    assertThat(request.maxOutputTokens()).isNull();
    assertThat(request.maxCompletionTokens()).isEqualTo(512);
  }

  @Test
  void request_notSet() {
    var request = request("gpt-5.1", null);
    assertThat(request.reasoningEffort()).isNull();
    assertThat(request.maxOutputTokens()).isNull();
    assertThat(request.maxCompletionTokens()).isEqualTo(512);
  }

  @ParameterizedTest
  @EnumSource(ReasoningEffort.class)
  void request_noReasoning(ReasoningEffort effort) {
    var request = request("gpt-4.1-mini", effort);
    assertThat(request).isEqualTo(request("gpt-4.1-mini", null));
    assertThat(request.reasoningEffort()).isNull();
    assertThat(request.temperature()).isEqualTo(0.5);
    assertThat(request.maxOutputTokens()).isEqualTo(512);
  }

  @Test
  void request_unknownModel() {
    var request = request("gpt-6-astra", ReasoningEffort.NONE);
    assertThat(request.reasoningEffort()).isEqualTo("low");
    assertThat(request.temperature()).isNull();
    assertThat(request.maxOutputTokens()).isNull();
    assertThat(request.maxCompletionTokens()).isEqualTo(512);
  }

  @Test
  void request_disabled(AppFixture fixture) {
    fixture.var(ReasoningEffortResolver.ENABLED, "false");
    var request = request("gpt-5.1", ReasoningEffort.NONE);
    assertThat(request).isEqualTo(request("gpt-5.1", null));
    assertThat(request.reasoningEffort()).isNull();
  }

  private static OpenAiChatRequestParameters request(String model, ReasoningEffort effort) {
    return OpenAiServiceConnector.buildOpenAiModel(ModelOptions.builder()
        .modelName(model)
        .temperature(0.5)
        .maxOutputTokens(512)
        .reasoningEffort(effort)
        .build())
        .build()
        .defaultRequestParameters();
  }
}
