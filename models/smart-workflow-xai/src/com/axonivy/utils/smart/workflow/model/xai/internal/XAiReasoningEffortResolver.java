package com.axonivy.utils.smart.workflow.model.xai.internal;

import java.util.Optional;
import java.util.Set;

import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

import ch.ivyteam.ivy.environment.Ivy;

public class XAiReasoningEffortResolver implements ReasoningEffortResolver<String> {

  // grok-4-1-fast is served by grok-4.3
  private static final Set<String> SUPPORTS_NONE = Set.of("grok-4-1-fast", "grok-4.3");
  private static final Set<String> ALWAYS_REASONS = Set.of("grok-4.5", "grok-4.6", "grok-4.7");
  private static final Set<String> NO_EFFORT = Set.of("grok-4.20-reasoning", "grok-4.20-non-reasoning");

  @Override
  public boolean isKnown(String modelName) {
    return SUPPORTS_NONE.contains(modelName) || ALWAYS_REASONS.contains(modelName)
        || NO_EFFORT.contains(modelName);
  }

  @Override
  public Optional<String> toOption(String modelName, ReasoningEffort effort) {
    if (NO_EFFORT.contains(modelName)) {
      return Optional.empty();
    }
    if (effort == ReasoningEffort.NONE && ALWAYS_REASONS.contains(modelName)) {
      return Optional.of(lowest(modelName));
    }
    if (effort == ReasoningEffort.NONE && !SUPPORTS_NONE.contains(modelName)) {
      // unknown: the latest models always reason
      return Optional.of(ReasoningEffort.LOW.getText());
    }
    return Optional.of(effort.getText());
  }

  private static String lowest(String modelName) {
    var low = ReasoningEffort.LOW.getText();
    Ivy.log().warn(Message.FALLBACK.formatted(modelName, ReasoningEffort.NONE, low));
    return low;
  }
}
