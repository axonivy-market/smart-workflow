package com.axonivy.utils.smart.workflow.model.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.model.gemini.internal.GeminiReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.gemini.internal.GeminiServiceConnector;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.test.log.LoggerAccess;
import dev.langchain4j.model.googleai.GeminiThinkingConfig;

@IvyTest
class TestGeminiReasoningEffort {

  @RegisterExtension
  LoggerAccess log = new LoggerAccess();

  private final GeminiReasoningEffortResolver resolver = new GeminiReasoningEffortResolver();

  @ParameterizedTest
  @CsvSource({
      "gemini-2.5-flash, NONE, 0",
      "gemini-2.5-flash, LOW, 1024",
      "gemini-2.5-flash, MEDIUM, 8192",
      "gemini-2.5-flash, HIGH, 24576",
      "gemini-2.5-pro, LOW, 1024",
      "gemini-2.5-pro, MEDIUM, 8192",
      "gemini-2.5-pro, HIGH, 24576"
  })
  void budget(String model, ReasoningEffort effort, int expected) {
    assertThat(resolver.resolve(model, effort)).contains(thinkingBudget(expected));
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void budget_proCanNotStopThinking() {
    assertThat(resolver.resolve("gemini-2.5-pro", ReasoningEffort.NONE)).contains(thinkingBudget(128));
    assertThat(log.warnings()).containsExactly("Model 'gemini-2.5-pro' does not support reasoning effort NONE. "
        + "Using a budget of 128 tokens instead.");
  }

  @ParameterizedTest
  @ValueSource(strings = {"gemini-2.0-flash", "gemini-2.0-flash-exp", "gemini-1.5-pro", "gemini-1.5-flash"})
  void noThinking(String model) {
    assertThat(resolver.resolve(model, ReasoningEffort.HIGH)).isEmpty();
    assertThat(log.warnings()).containsExactly(
        "Ignoring reasoning effort HIGH, because it is not supported for model '" + model + "'.");
  }

  @Test
  void noThinking_none() {
    assertThat(resolver.resolve("gemini-2.0-flash", ReasoningEffort.NONE)).isEmpty();
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest(name = "{0} {1} -> {2}")
  @CsvSource({
      "gemini-3.6-flash, NONE, 1024", "gemini-3.6-flash, LOW, 1024", "gemini-3.6-flash, MEDIUM, 8192",
      "gemini-3.6-flash, HIGH, 24576",
      "gemini-2.5-flash-lite, NONE, 1024", "unknown, HIGH, 24576"})
  void unknownModel_likeLatestModels(String model, ReasoningEffort effort, int expected) {
    assertThat(resolver.resolve(model, effort)).contains(thinkingBudget(expected));
    assertThat(GeminiReasoningEffortResolver.budget(model, effort))
        .as("the trace records what is sent")
        .contains(expected);
    var sent = effort == ReasoningEffort.NONE ? ReasoningEffort.LOW : effort;
    assertThat(log.warnings()).containsExactly("Model '" + model + "' is unknown. Reasoning effort " + effort
        + " is sent as " + sent + ", like for the latest known models.");
  }

  @Test
  void notSet() {
    assertThat(resolver.resolve("gemini-2.5-flash", null)).isEmpty();
  }

  @Test
  void disabled(AppFixture fixture) {
    fixture.var(ReasoningEffortResolver.ENABLED, "false");
    assertThat(resolver.resolve("gemini-2.5-flash", ReasoningEffort.HIGH)).isEmpty();
    assertThat(resolver.resolve("unknown", ReasoningEffort.HIGH)).isEmpty();
    assertThat(GeminiReasoningEffortResolver.budget("gemini-2.5-flash", ReasoningEffort.HIGH))
        .as("the trace records nothing, as nothing is sent")
        .isEmpty();
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void request() {
    var builder = GeminiServiceConnector.buildGeminiModel(ModelOptions.builder()
        .modelName("gemini-2.5-flash")
        .reasoningEffort(ReasoningEffort.LOW)
        .build());
    assertThat(builder).extracting("thinkingConfig").isEqualTo(thinkingBudget(1024));
    assertThat(builder).extracting("returnThinking", "sendThinking")
        .as("thought signatures are sent back with tool results")
        .containsExactly(true, true);
  }

  private static GeminiThinkingConfig thinkingBudget(int tokens) {
    return GeminiThinkingConfig.builder().thinkingBudget(tokens).build();
  }
}
