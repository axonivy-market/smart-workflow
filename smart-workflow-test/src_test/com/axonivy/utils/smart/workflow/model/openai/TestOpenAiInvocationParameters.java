package com.axonivy.utils.smart.workflow.model.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.model.openai.OpenAiModelProvider.InvocationParams;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;

import ch.ivyteam.ivy.environment.IvyTest;
import dev.langchain4j.model.chat.ChatModel;

@IvyTest
class TestOpenAiInvocationParameters {

  private final OpenAiModelProvider provider = new OpenAiModelProvider();

  @Test
  void reasoning() {
    var params = invocationParameters("gpt-5.1", ReasoningEffort.HIGH, 512);
    assertThat(params).containsExactly(
        entry(InvocationParams.REASONING_EFFORT, "high"),
        entry(InvocationParams.MAX_COMPLETION_TOKENS, 512));
  }

  @Test
  void reasoning_withoutMaxTokens() {
    var params = invocationParameters("gpt-5.1", ReasoningEffort.HIGH, null);
    assertThat(params).containsExactly(entry(InvocationParams.REASONING_EFFORT, "high"));
  }

  @Test
  void notReasoning() {
    var params = invocationParameters("gpt-4.1-mini", null, 512);
    assertThat(params)
        .as("common parameters, such as max tokens, are recorded by the tracing itself")
        .isEmpty();
  }

  @Test
  void otherModel() {
    var options = ModelOptions.builder().reasoningEffort(ReasoningEffort.HIGH).build();
    assertThat(provider.invocationParameters(new ChatModel() {}, options)).isEmpty();
  }

  private Map<String, Object> invocationParameters(String model, ReasoningEffort effort, Integer maxTokens) {
    var options = ModelOptions.builder()
        .modelName(model)
        .maxOutputTokens(maxTokens)
        .reasoningEffort(effort)
        .build();
    return provider.invocationParameters(provider.setup(options), options);
  }
}
