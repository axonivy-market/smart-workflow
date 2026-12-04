package com.axonivy.utils.smart.workflow.model.xai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.xai.internal.XAiReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.xai.internal.XAiServiceConnector;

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
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"grok-4-1-mini", "grok-4-1-large", "grok-4-1-max", "grok-4-1-mini-code",
      "grok-4-1-large-code", "grok-4-1-max-code"})
  void notSupported(String model) {
    assertThat(resolver.resolve(model, ReasoningEffort.HIGH)).isEmpty();
    assertThat(log.warnings()).containsExactly(
        "Ignoring reasoning effort HIGH, because it is not supported for model '" + model + "'.");
  }

  @Test
  void notSet() {
    assertThat(resolver.resolve("grok-4-1-fast", null)).isEmpty();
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
  void request_notSupported() {
    var request = XAiServiceConnector.buildOpenAiModel(ModelOptions.builder()
        .modelName("grok-4-1-mini")
        .reasoningEffort(ReasoningEffort.MEDIUM)
        .build())
        .build()
        .defaultRequestParameters();
    assertThat(request.reasoningEffort()).isNull();
  }
}
