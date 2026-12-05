package com.axonivy.utils.smart.workflow.model.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.model.openai.OpenAiModelProvider.InvocationParams;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;

import ch.ivyteam.ivy.environment.IvyTest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;

@IvyTest
class TestOpenAiInvocationParameters {

  private final OpenAiModelProvider provider = new OpenAiModelProvider();

  @Test
  void reasoning() {
    var params = provider.invocationParameters(parameters("gpt-5", ReasoningEffort.HIGH, 512));
    assertThat(params).containsExactly(
        entry(InvocationParams.REASONING_EFFORT, "high"),
        entry(InvocationParams.MAX_COMPLETION_TOKENS, 512));
  }

  @Test
  void reasoning_withoutMaxTokens() {
    var params = provider.invocationParameters(parameters("gpt-5", ReasoningEffort.HIGH, null));
    assertThat(params).containsExactly(entry(InvocationParams.REASONING_EFFORT, "high"));
  }

  @Test
  void notReasoning() {
    var params = provider.invocationParameters(parameters("gpt-4.1-mini", null, 512));
    assertThat(params)
        .as("common parameters, such as max tokens, are recorded by the tracing itself")
        .isEmpty();
  }

  @Test
  void commonParameters() {
    assertThat(provider.invocationParameters(ChatRequestParameters.builder().build())).isEmpty();
  }

  private static ChatRequestParameters parameters(String model, ReasoningEffort effort, Integer maxTokens) {
    return OpenAiServiceConnector.buildOpenAiModel(ModelOptions.builder()
        .modelName(model)
        .maxOutputTokens(maxTokens)
        .reasoningEffort(effort)
        .build())
        .build()
        .defaultRequestParameters();
  }
}
