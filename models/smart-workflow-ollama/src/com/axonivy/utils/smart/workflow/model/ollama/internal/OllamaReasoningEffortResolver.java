package com.axonivy.utils.smart.workflow.model.ollama.internal;

import java.util.Optional;

import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

/**
 * Users can pull any model, so the effort is sent to every model. Ollama rejects it for models that cannot
 * think, with "does not support thinking".
 */
public class OllamaReasoningEffortResolver implements ReasoningEffortResolver<Boolean> {

  @Override
  public Optional<Boolean> toOption(String modelName, ReasoningEffort effort) {
    return Optional.of(effort != ReasoningEffort.NONE);
  }
}
