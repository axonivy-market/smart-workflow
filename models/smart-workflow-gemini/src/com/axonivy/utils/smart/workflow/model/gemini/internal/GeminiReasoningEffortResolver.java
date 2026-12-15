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

  private interface Budget {
    int OFF = 0;
    int PRO_MINIMUM = 128;
    int LOW = 1024;
    int MEDIUM = 8192;
    int HIGH = 24576;
  }

  @Override
  public boolean takesNoEffort(String modelName) {
    return noThinking(modelName);
  }

  private static boolean noThinking(String modelName) {
    return !USES_BUDGET.contains(modelName) && Stream.of(GoogleAiGeminiChatModelName.values())
        .anyMatch(model -> model.getName().equals(modelName));
  }

  @Override
  public boolean isKnown(String modelName) {
    return USES_BUDGET.contains(modelName);
  }

  @Override
  public Optional<GeminiThinkingConfig> toOption(String modelName, ReasoningEffort effort) {
    var budget = budget(modelName, effort);
    budget.filter(tokens -> effort == ReasoningEffort.NONE && tokens != Budget.OFF)
        .ifPresent(tokens -> Ivy.log().warn(Message.FALLBACK.formatted(modelName, effort,
            "a budget of " + tokens + " tokens")));
    return budget.map(tokens -> GeminiThinkingConfig.builder().thinkingBudget(tokens).build());
  }

  public static Optional<Integer> budget(String modelName, ReasoningEffort effort) {
    if (effort == null || !ReasoningEffortResolver.isReasoningEnabled() || noThinking(modelName)) {
      return Optional.empty();
    }
    if (effort == ReasoningEffort.NONE && !USES_BUDGET.contains(modelName)) {
      // unknown: low is the lowest budget that all the latest models accept
      return Optional.of(Budget.LOW);
    }
    return Optional.of(switch (effort) {
      case NONE -> FLASH.equals(modelName) ? Budget.OFF : Budget.PRO_MINIMUM;
      case LOW -> Budget.LOW;
      case MEDIUM -> Budget.MEDIUM;
      case HIGH -> Budget.HIGH;
    });
  }
}
