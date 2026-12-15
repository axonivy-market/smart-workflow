package com.axonivy.utils.smart.workflow.model.spi;

import java.util.Optional;

import com.axonivy.utils.smart.workflow.utils.IvyVar;

import ch.ivyteam.ivy.environment.Ivy;

public interface ReasoningEffortResolver<T> {

  /** false sends no reasoning effort to any model */
  String ENABLED = "AI.Reasoning.Enabled";

  interface Message {
    String FALLBACK = "Model '%s' does not support reasoning effort %s. Using %s instead.";
    String UNSUPPORTED = "Ignoring reasoning effort %s, because it is not supported for %s.";
    String UNKNOWN_MODEL = "Model '%s' is unknown. Reasoning effort %s is sent as %s, like for the latest known models.";
  }

  Optional<T> toOption(String modelName, ReasoningEffort effort);

  default boolean isKnown(String modelName) {
    return true;
  }

  /**
   * @return true for a model that is checked and takes no reasoning effort
   */
  default boolean takesNoEffort(String modelName) {
    return false;
  }

  default Optional<T> resolve(String modelName, ReasoningEffort effort) {
    if (effort == null || !isReasoningEnabled()) {
      return Optional.empty();
    }
    if (takesNoEffort(modelName)) {
      return unsupported(modelName, effort);
    }
    if (!isKnown(modelName)) {
      // the latest models can not stop reasoning
      var sent = effort == ReasoningEffort.NONE ? ReasoningEffort.LOW : effort;
      Ivy.log().warn(Message.UNKNOWN_MODEL.formatted(modelName, effort, sent));
      return toOption(modelName, sent);
    }
    return toOption(modelName, effort).or(() -> unsupported(modelName, effort));
  }

  private Optional<T> unsupported(String modelName, ReasoningEffort effort) {
    if (effort != ReasoningEffort.NONE) {
      Ivy.log().warn(Message.UNSUPPORTED.formatted(effort, "model '" + modelName + "'"));
    }
    return Optional.empty();
  }

  static boolean isReasoningEnabled() {
    return IvyVar.bool(ENABLED);
  }
}
