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
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver.Message;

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
      "gemini-helium, MINIMAL, minimal",
      "gemini-helium, XHIGH, xhigh",
      "gemini-4-neon, XHIGH, xhigh",
      "gemini-4-hydrogen, HIGH, high",
      "gemini-4-carbon, MEDIUM, medium",
      "gemini-3.8-flash, LOW, low",
      "gemini-3.6-flash, MINIMAL, minimal",
      "gemini-3.5-flash-lite, HIGH, high"
  })
  void thinkingLevel(String model, ReasoningEffort effort, String expected) {
    assertThat(resolver.resolve(model, effort)).contains(thinkingLevel(expected));
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void none_usesMinimumSupportedLevel() {
    assertThat(resolver.resolve("gemini-3.6-flash", ReasoningEffort.NONE))
        .contains(thinkingLevel("minimal"));
    assertThat(log.warnings())
        .containsExactly(Message.FALLBACK.formatted("gemini-3.6-flash", ReasoningEffort.NONE,
            "a thinking level of minimal"));
  }

  @ParameterizedTest(name = "{0} {1} -> {2}")
  @CsvSource({ "unlisted-gemini-model, NONE, low", "unlisted-gemini-model, HIGH, high" })
  void unknownModel_likeLatestModels(String model, ReasoningEffort effort, String expected) {
    assertThat(resolver.resolve(model, effort)).contains(thinkingLevel(expected));
    var sent = effort == ReasoningEffort.NONE ? ReasoningEffort.LOW : effort;
    assertThat(log.warnings()).containsExactly(Message.UNKNOWN_MODEL.formatted(model, effort, sent));
  }

  @Test
  void notSet() {
    assertThat(resolver.resolve("gemini-helium", null)).isEmpty();
  }

  @Test
  void unsupportedModel() {
    assertThat(resolver.resolve("gemini-3.8-flash-tts", ReasoningEffort.HIGH)).isEmpty();
    assertThat(log.warnings())
        .containsExactly(Message.UNSUPPORTED.formatted(ReasoningEffort.HIGH, "model 'gemini-3.8-flash-tts'"));
  }

  @Test
  void disabled(AppFixture fixture) {
    fixture.var(ReasoningEffortResolver.ENABLED, "false");
    assertThat(resolver.resolve("gemini-helium", ReasoningEffort.HIGH)).isEmpty();
    assertThat(resolver.resolve("unknown", ReasoningEffort.HIGH)).isEmpty();
    assertThat(GeminiReasoningEffortResolver.thinkingLevel("gemini-helium", ReasoningEffort.HIGH))
        .as("the trace records nothing when nothing is sent")
        .isEmpty();
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void request() {
    var builder = GeminiServiceConnector.buildGeminiModel(ModelOptions.builder()
        .modelName("gemini-helium")
        .reasoningEffort(ReasoningEffort.LOW)
        .build());
    assertThat(builder).extracting("thinkingConfig").isEqualTo(thinkingLevel("low"));
    assertThat(builder).extracting("returnThinking", "sendThinking")
        .as("thought signatures are sent back with tool results")
        .containsExactly(true, true);
  }

  private static GeminiThinkingConfig thinkingLevel(String level) {
    return GeminiThinkingConfig.builder().thinkingLevel(level).build();
  }
}
