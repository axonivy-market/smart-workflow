package com.axonivy.utils.smart.workflow.model.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.axonivy.utils.smart.workflow.model.gemini.GeminiModelProvider.InvocationParams;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver.Message;

import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.test.log.LoggerAccess;

@IvyTest
class TestGeminiInvocationParameters {

  @RegisterExtension
  LoggerAccess log = new LoggerAccess();

  private final GeminiModelProvider provider = new GeminiModelProvider();

  @Test
  void thinkingBudget() {
    var params = invocationParameters("gemini-2.5-flash", ReasoningEffort.HIGH);
    assertThat(params).containsExactly(entry(InvocationParams.THINKING_BUDGET, 24576));
  }

  @Test
  void thinkingOff() {
    var params = invocationParameters("gemini-2.5-flash", ReasoningEffort.NONE);
    assertThat(params).containsExactly(entry(InvocationParams.THINKING_BUDGET, 0));
  }

  @Test
  void proCanNotStopThinking_warnsOnce() {
    var params = invocationParameters("gemini-2.5-pro", ReasoningEffort.NONE);
    assertThat(params).containsExactly(entry(InvocationParams.THINKING_BUDGET, 128));
    assertThat(log.warnings())
        .as("only setup warns about the fallback, not the trace")
        .containsExactly(Message.FALLBACK.formatted("gemini-2.5-pro", ReasoningEffort.NONE, "a budget of 128 tokens"));
  }

  @Test
  void notSet() {
    assertThat(invocationParameters("gemini-2.5-flash", null)).isEmpty();
  }

  @Test
  void notSupported() {
    assertThat(invocationParameters("gemini-2.0-flash", ReasoningEffort.HIGH)).isEmpty();
  }

  private Map<String, Object> invocationParameters(String model, ReasoningEffort effort) {
    var options = ModelOptions.builder()
        .modelName(model)
        .reasoningEffort(effort)
        .build();
    return provider.invocationParameters(provider.setup(options), options);
  }
}
