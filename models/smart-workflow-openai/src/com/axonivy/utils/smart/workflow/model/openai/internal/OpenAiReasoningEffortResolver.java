package com.axonivy.utils.smart.workflow.model.openai.internal;

import java.util.Optional;

import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

import ch.ivyteam.ivy.environment.Ivy;

public class OpenAiReasoningEffortResolver implements ReasoningEffortResolver<String> {

  @Override
  public boolean isKnownNonReasoningModel(String modelName) {
    return OpenAiModel.find(modelName).filter(model -> model.lowestEffort().isEmpty()).isPresent();
  }

  @Override
  public boolean isKnownReasoningModel(String modelName) {
    return OpenAiModel.find(modelName).flatMap(OpenAiModel::lowestEffort).isPresent();
  }

  @Override
  public Optional<String> toOption(String modelName, ReasoningEffort effort) {
    var lowest = OpenAiModel.find(modelName).flatMap(OpenAiModel::lowestEffort);
    if (lowest.isPresent() && effort.compareTo(lowest.get()) < 0) {
      var sent = lowest.get().getText();
      Ivy.log().warn(Message.FALLBACK.formatted(modelName, effort, sent));
      return Optional.of(sent);
    }
    return Optional.of(effort.getText());
  }
}
