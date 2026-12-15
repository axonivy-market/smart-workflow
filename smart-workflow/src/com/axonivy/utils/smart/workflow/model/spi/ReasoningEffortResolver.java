package com.axonivy.utils.smart.workflow.model.spi;

import java.util.Optional;

import org.apache.commons.lang3.StringUtils;

import ch.ivyteam.ivy.environment.Ivy;

public interface ReasoningEffortResolver<T> {

  /** false sends no reasoning effort to any model */
  String ENABLED = "AI.Reasoning.Enabled";

  interface Message {
    String FALLBACK = "Model '%s' does not support reasoning effort %s. Using %s instead.";
    String UNSUPPORTED = "Ignoring reasoning effort %s, because it is not supported for %s.";
    String UNKNOWN_MODEL = "Model '%s' is unknown. Reasoning effort %s is sent as %s, like for the latest known models.";
  }

  /**
   * @return the option of the vendor for a model. A model that is not {@link #isKnown(String) known} gets the option
   *         of the latest known models. Empty for a model without reasoning.
   */
  Optional<T> toOption(String modelName, ReasoningEffort effort);

  default boolean isKnown(String modelName) {
    return true;
  }

  /**
   * @return the option as it reads in a log message
   */
  default String describe(T option) {
    return String.valueOf(option);
  }

  default Optional<T> resolve(String modelName, ReasoningEffort effort) {
    if (effort == null || !enabled()) {
      return Optional.empty();
    }
    var option = toOption(modelName, effort);
    if (!isKnown(modelName)) {
      option.ifPresent(value -> Ivy.log().warn(Message.UNKNOWN_MODEL.formatted(modelName, effort, describe(value))));
    } else if (option.isEmpty() && effort != ReasoningEffort.NONE) {
      Ivy.log().warn(Message.UNSUPPORTED.formatted(effort, "model '" + modelName + "'"));
    }
    return option;
  }

  static boolean enabled() {
    return !"false".equalsIgnoreCase(StringUtils.trim(Ivy.var().get(ENABLED)));
  }
}
