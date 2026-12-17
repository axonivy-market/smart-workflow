package com.axonivy.utils.smart.workflow.model.ollama;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.axonivy.utils.smart.workflow.model.ollama.OllamaModelProvider.InvocationParams;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;

import ch.ivyteam.ivy.environment.IvyTest;

@IvyTest
class TestOllamaInvocationParameters {

  private final OllamaModelProvider provider = new OllamaModelProvider();

  @ParameterizedTest
  @CsvSource({"NONE, false", "LOW, true", "HIGH, true"})
  void think(ReasoningEffort effort, boolean expected) {
    var params = invocationParameters("qwen3:0.6b", effort);
    assertThat(params).containsExactly(entry(InvocationParams.THINK, expected));
  }

  @Test
  void anyModel() {
    assertThat(invocationParameters("llama3.2", ReasoningEffort.HIGH))
        .containsExactly(entry(InvocationParams.THINK, true));
  }

  @Test
  void notSet() {
    assertThat(invocationParameters("qwen3:0.6b", null)).isEmpty();
  }

  private Map<String, Object> invocationParameters(String model, ReasoningEffort effort) {
    var options = ModelOptions.builder()
        .modelName(model)
        .reasoningEffort(effort)
        .build();
    return provider.invocationParameters(provider.setup(options), options);
  }
}
