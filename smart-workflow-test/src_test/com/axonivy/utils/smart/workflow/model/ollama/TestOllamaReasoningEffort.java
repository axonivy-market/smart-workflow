package com.axonivy.utils.smart.workflow.model.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.model.ollama.internal.OllamaReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.ollama.internal.OllamaServiceConnector;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.test.log.LoggerAccess;

@IvyTest
class TestOllamaReasoningEffort {

  @RegisterExtension
  LoggerAccess log = new LoggerAccess();

  private final OllamaReasoningEffortResolver resolver = new OllamaReasoningEffortResolver();

  @ParameterizedTest
  @CsvSource({"NONE, false", "LOW, true", "MEDIUM, true", "HIGH, true"})
  void effort(ReasoningEffort effort, boolean expected) {
    assertThat(resolver.resolve("qwen3:30b", effort)).contains(expected);
    assertThat(resolver.resolve("gemma4", effort)).contains(expected);
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"llama3.2", "llava:13b", "gemma3:27b", "gpt-oss:20b", "my-custom-model:latest"})
  void anyModel(String model) {
    assertThat(resolver.resolve(model, ReasoningEffort.HIGH))
        .as("users can pull any model, so Ollama decides whether it can think")
        .contains(true);
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void notSet() {
    assertThat(resolver.resolve("qwen3", null)).isEmpty();
  }

  @Test
  void disabled(AppFixture fixture) {
    fixture.var(ReasoningEffortResolver.ENABLED, "false");
    assertThat(resolver.resolve("qwen3", ReasoningEffort.HIGH)).isEmpty();
    var builder = OllamaServiceConnector.buildChatModel(ModelOptions.builder()
        .modelName("qwen3")
        .reasoningEffort(ReasoningEffort.HIGH)
        .build());
    assertThat(builder).extracting("think").isNull();
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"qwen3, true", "llama3.2, true"})
  void request(String model, Boolean expected) {
    var builder = OllamaServiceConnector.buildChatModel(ModelOptions.builder()
        .modelName(model)
        .reasoningEffort(ReasoningEffort.LOW)
        .build());
    assertThat(builder).extracting("think").isEqualTo(expected);
  }
}
