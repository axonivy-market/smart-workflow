package com.axonivy.utils.smart.workflow.model.xai.internal;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

import ch.ivyteam.ivy.environment.Ivy;

public class XAiReasoningEffortResolver implements ReasoningEffortResolver<String> {

  // grok-4-1-fast is served by grok-4.3
  private static final Set<String> SUPPORTS_NONE = Set.of("grok-4-1-fast", "grok-4.3");
  private static final Set<String> CANNOT_STOP = Set.of("grok-4.5", "grok-4.6", "grok-4.7");

  @Override
  public Optional<String> toOption(String modelName, ReasoningEffort effort) {
    var model = modelName.toLowerCase(Locale.ROOT);
    if (SUPPORTS_NONE.contains(model)) {
      return Optional.of(effort.getText());
    }
    if (CANNOT_STOP.contains(model)) {
      return Optional.of(effort == ReasoningEffort.NONE ? lowest(modelName) : effort.getText());
    }
    // other models, such as grok-4.20-reasoning, reject the parameter
    return Optional.empty();
  }

  private static String lowest(String modelName) {
    var low = ReasoningEffort.LOW.getText();
    Ivy.log().warn(Message.FALLBACK.formatted(modelName, ReasoningEffort.NONE, low));
    return low;
  }
}
