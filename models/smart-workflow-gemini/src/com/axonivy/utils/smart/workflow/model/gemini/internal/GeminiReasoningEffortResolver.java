package com.axonivy.utils.smart.workflow.model.gemini.internal;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import com.axonivy.utils.smart.workflow.model.gemini.internal.enums.GoogleAiGeminiChatModelName;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.googleai.GeminiThinkingConfig;

public class GeminiReasoningEffortResolver implements ReasoningEffortResolver<GeminiThinkingConfig> {

  private static final String PRO = GoogleAiGeminiChatModelName.GEMINI_2_5_PRO.getName();
  private static final String FLASH = GoogleAiGeminiChatModelName.GEMINI_2_5_FLASH.getName();
  private static final Set<String> USES_BUDGET = Set.of(PRO, FLASH);

  // see https://ai.google.dev/gemini-api/docs/openai
  private interface Budget {
    int OFF = 0;
    int PRO_MINIMUM = 128;
    int LOW = 1024;
    int MEDIUM = 8192;
    int HIGH = 24576;
  }

  @Override
  public boolean isKnown(String modelName) {
    return known(modelName);
  }

  private static boolean known(String modelName) {
    return Stream.of(GoogleAiGeminiChatModelName.values())
        .anyMatch(model -> model.getName().equals(modelName));
  }

  @Override
  public Optional<GeminiThinkingConfig> toOption(String modelName, ReasoningEffort effort) {
    var budget = budget(modelName, effort);
    budget.filter(tokens -> effort == ReasoningEffort.NONE && PRO.equals(modelName))
        .ifPresent(tokens -> Ivy.log().warn(Message.FALLBACK.formatted(modelName, effort, describe(tokens))));
    return budget.map(tokens -> GeminiThinkingConfig.builder().thinkingBudget(tokens).build());
  }

  @Override
  public String describe(GeminiThinkingConfig option) {
    return describe(option.thinkingBudget());
  }

  private static String describe(Integer tokens) {
    return "a budget of " + tokens + " tokens";
  }

  /**
   * @return the budget that is sent for a model
   */
  public static Optional<Integer> budget(String modelName, ReasoningEffort effort) {
    if (effort == null || !ReasoningEffortResolver.enabled()) {
      return Optional.empty();
    }
    if (known(modelName) && !USES_BUDGET.contains(modelName)) {
      return Optional.empty();
    }
    return Optional.of(switch (effort) {
      case NONE -> lowest(modelName);
      case LOW -> Budget.LOW;
      case MEDIUM -> Budget.MEDIUM;
      case HIGH -> Budget.HIGH;
    });
  }

  private static int lowest(String modelName) {
    if (FLASH.equals(modelName)) {
      return Budget.OFF;
    }
    if (PRO.equals(modelName)) {
      return Budget.PRO_MINIMUM;
    }
    // unknown: low is the lowest budget that all the latest models accept
    return Budget.LOW;
  }
}
