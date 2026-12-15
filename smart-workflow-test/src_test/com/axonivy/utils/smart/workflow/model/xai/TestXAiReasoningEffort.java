package com.axonivy.utils.smart.workflow.model.xai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.xai.internal.XAiReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.xai.internal.XAiServiceConnector;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.test.log.LoggerAccess;

@IvyTest
class TestXAiReasoningEffort {

  @RegisterExtension
  LoggerAccess log = new LoggerAccess();

  private final XAiReasoningEffortResolver resolver = new XAiReasoningEffortResolver();

  @ParameterizedTest
  @EnumSource
  void effort(ReasoningEffort effort) {
    assertThat(resolver.resolve("grok-4-1-fast", effort)).contains(effort.getText());
    assertThat(resolver.resolve("grok-4.3", effort)).contains(effort.getText());
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"LOW, low", "MEDIUM, medium", "HIGH, high"})
  void alwaysReasons(ReasoningEffort effort, String expected) {
    assertThat(resolver.resolve("grok-4.5", effort)).contains(expected);
    assertThat(resolver.resolve("grok-4.6", effort)).contains(expected);
    assertThat(resolver.resolve("grok-4.7", effort)).contains(expected);
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"grok-4.5", "grok-4.6", "grok-4.7"})
  void none_usesLowInstead(String model) {
    assertThat(resolver.resolve(model, ReasoningEffort.NONE)).contains("low");
    assertThat(log.warnings()).containsExactly(
        "Model '" + model + "' does not support reasoning effort NONE. Using low instead.");
  }

  @ParameterizedTest
  @ValueSource(strings = {"grok-4.20-reasoning", "grok-4.20-non-reasoning"})
  void noEffort(String model) {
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
      "grok-4-1-mini, NONE, low", "grok-4-1-mini, LOW, low", "grok-4-1-mini, MEDIUM, medium",
      "grok-4-1-mini, HIGH, high",
      "grok-5, NONE, low", "unknown, HIGH, high"})
  void unknownModel_likeLatestModels(String model, ReasoningEffort effort, String expected) {
    assertThat(resolver.resolve(model, effort)).contains(expected);
    assertThat(log.warnings()).containsExactly("Model '" + model + "' is unknown. Reasoning effort " + effort
        + " is sent as " + expected.toUpperCase() + ", like for the latest known models.");
  }

  @Test
  void notSet() {
    assertThat(resolver.resolve("grok-4-1-fast", null)).isEmpty();
    assertThat(resolver.resolve("unknown", null)).isEmpty();
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void disabled(AppFixture fixture) {
    fixture.var(ReasoningEffortResolver.ENABLED, "false");
    assertThat(resolver.resolve("grok-4-1-fast", ReasoningEffort.HIGH)).isEmpty();
    assertThat(resolver.resolve("unknown", ReasoningEffort.HIGH)).isEmpty();
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void request() {
    var request = XAiServiceConnector.buildOpenAiModel(ModelOptions.builder()
        .modelName("grok-4-1-fast")
        .temperature(0.7)
        .reasoningEffort(ReasoningEffort.MEDIUM)
        .build())
        .build()
        .defaultRequestParameters();
    assertThat(request.reasoningEffort()).isEqualTo("medium");
    assertThat(request.temperature()).isEqualTo(0.7);
  }

  @Test
  void request_noEffort() {
    var request = XAiServiceConnector.buildOpenAiModel(ModelOptions.builder()
        .modelName("grok-4.20-reasoning")
        .reasoningEffort(ReasoningEffort.MEDIUM)
        .build())
        .build()
        .defaultRequestParameters();
    assertThat(request.reasoningEffort()).isNull();
  }

  @Test
  void request_unknownModel() {
    var request = XAiServiceConnector.buildOpenAiModel(ModelOptions.builder()
        .modelName("grok-5")
        .reasoningEffort(ReasoningEffort.MEDIUM)
        .build())
        .build()
        .defaultRequestParameters();
    assertThat(request.reasoningEffort()).isEqualTo("medium");
  }
}
