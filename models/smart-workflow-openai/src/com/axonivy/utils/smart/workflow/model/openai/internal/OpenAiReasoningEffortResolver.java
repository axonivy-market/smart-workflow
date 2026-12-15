package com.axonivy.utils.smart.workflow.model.openai.internal;

import java.util.Optional;

import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.utils.KnownOpenAiModel;

public class OpenAiReasoningEffortResolver implements ReasoningEffortResolver<String> {

  @Override
  public boolean isKnown(String modelName) {
    return KnownOpenAiModel.find(modelName).isPresent();
  }

  @Override
  public Optional<String> toOption(String modelName, ReasoningEffort effort) {
    var model = KnownOpenAiModel.find(modelName);
    if (model.isEmpty()) {
      return Optional.empty();
    }
    return switch (model.get().reasoning()) {
      case UNSUPPORTED -> Optional.empty();
      case SUPPORTS_NONE -> Optional.of(effort.getText());
    };
  }
}
