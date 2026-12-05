package com.axonivy.utils.smart.workflow.model.xai.internal;

import java.util.Optional;

import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

public class XAiReasoningEffortResolver implements ReasoningEffortResolver<String> {

  // answered by grok-4.3, the other models of the list return 404
  private static final String SUPPORTED = "grok-4-1-fast";

  @Override
  public Optional<String> toOption(String modelName, ReasoningEffort effort) {
    if (!SUPPORTED.equalsIgnoreCase(modelName)) {
      return Optional.empty();
    }
    return Optional.of(effort.getText());
  }
}
