package com.axonivy.utils.smart.workflow.model.xai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver.Message;
import com.axonivy.utils.smart.workflow.model.xai.XAiModelProvider.InvocationParams;

import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.test.log.LoggerAccess;

@IvyTest
class TestXAiInvocationParameters {

  @RegisterExtension
  LoggerAccess log = new LoggerAccess();

  private final XAiModelProvider provider = new XAiModelProvider();

  @Test
  void reasoning() {
    var params = invocationParameters("grok-4-1-fast", ReasoningEffort.HIGH);
    assertThat(params).containsExactly(entry(InvocationParams.REASONING_EFFORT, "high"));
  }

  @Test
  void alwaysReasons_recordsLow() {
    var params = invocationParameters("grok-4.5", ReasoningEffort.NONE);
    assertThat(params).containsExactly(entry(InvocationParams.REASONING_EFFORT, "low"));
  }

  @Test
  void noEffort_warnsOnce() {
    assertThat(invocationParameters("grok-4.20-reasoning", ReasoningEffort.HIGH)).isEmpty();
    assertThat(log.warnings())
        .as("only setup warns, not the trace")
        .containsExactly(Message.UNSUPPORTED.formatted(ReasoningEffort.HIGH, "model 'grok-4.20-reasoning'"));
  }

  @Test
  void unknownModel_recordsWhatIsSent() {
    var params = invocationParameters("grok-5", ReasoningEffort.NONE);
    assertThat(params).containsExactly(entry(InvocationParams.REASONING_EFFORT, "low"));
  }

  @Test
  void notSet() {
    assertThat(invocationParameters("grok-4-1-fast", null)).isEmpty();
  }

  private Map<String, Object> invocationParameters(String model, ReasoningEffort effort) {
    var options = ModelOptions.builder()
        .modelName(model)
        .reasoningEffort(effort)
        .build();
    return provider.invocationParameters(provider.setup(options), options);
  }
}
