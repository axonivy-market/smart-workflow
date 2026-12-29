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
  void thinkingLevel() {
    var params = invocationParameters("gemini-helium", ReasoningEffort.HIGH);
    assertThat(params).containsExactly(entry(InvocationParams.THINKING_LEVEL, "high"));
  }

  @Test
  void thinkingMinimum() {
    var params = invocationParameters("gemini-helium", ReasoningEffort.NONE);
    assertThat(params).containsExactly(entry(InvocationParams.THINKING_LEVEL, "minimal"));
  }

  @Test
  void unsupportedEffort_warnsOnce() {
    var params = invocationParameters("gemini-4-carbon", ReasoningEffort.XHIGH);
    assertThat(params).containsExactly(entry(InvocationParams.THINKING_LEVEL, "high"));
    assertThat(log.warnings())
        .as("only setup warns about the fallback, not the trace")
        .containsExactly(Message.FALLBACK.formatted("gemini-4-carbon", ReasoningEffort.XHIGH,
            "a thinking level of high"));
  }

  @Test
  void notSet() {
    assertThat(invocationParameters("gemini-helium", null)).isEmpty();
  }

  @Test
  void notSupported() {
    assertThat(invocationParameters("gemini-3.8-flash-lite-tts", ReasoningEffort.HIGH)).isEmpty();
  }

  private Map<String, Object> invocationParameters(String model, ReasoningEffort effort) {
    var options = ModelOptions.builder()
        .modelName(model)
        .reasoningEffort(effort)
        .build();
    return provider.invocationParameters(provider.setup(options), options);
  }
}
