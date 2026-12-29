package com.axonivy.utils.smart.workflow.model.gemini.internal;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import com.axonivy.utils.smart.workflow.model.gemini.internal.enums.GoogleAiGeminiChatModelName;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.googleai.GeminiThinkingConfig;

public class GeminiReasoningEffortResolver implements ReasoningEffortResolver<GeminiThinkingConfig> {

  private static final String HELIUM = GoogleAiGeminiChatModelName.GEMINI_HELIUM.getName();
  private static final String GEMINI_4_NEON = GoogleAiGeminiChatModelName.GEMINI_4_NEON.getName();
  private static final String GEMINI_4_HYDROGEN = GoogleAiGeminiChatModelName.GEMINI_4_HYDROGEN.getName();
  private static final Map<String, String> MINIMUM_LEVEL = Map.of(
      HELIUM, "minimal",
      GEMINI_4_NEON, "low",
      GEMINI_4_HYDROGEN, "low",
      GoogleAiGeminiChatModelName.GEMINI_4_CARBON.getName(), "low",
      GoogleAiGeminiChatModelName.GEMINI_3_8_FLASH.getName(), "low",
      GoogleAiGeminiChatModelName.GEMINI_3_6_FLASH.getName(), "minimal",
      GoogleAiGeminiChatModelName.GEMINI_3_5_FLASH_LITE.getName(), "minimal");
  private static final Set<String> SUPPORTS_XHIGH = Set.of(HELIUM, GEMINI_4_NEON, GEMINI_4_HYDROGEN);

  @Override
  public boolean isKnownNonReasoningModel(String modelName) {
    return noThinking(modelName);
  }

  private static boolean noThinking(String modelName) {
    return isKnownModel(modelName) && !MINIMUM_LEVEL.containsKey(modelName);
  }

  private static boolean isKnownModel(String modelName) {
    return Stream.of(GoogleAiGeminiChatModelName.values()).anyMatch(model -> model.getName().equals(modelName));
  }

  @Override
  public boolean isKnownReasoningModel(String modelName) {
    return MINIMUM_LEVEL.containsKey(modelName);
  }

  @Override
  public Optional<GeminiThinkingConfig> toOption(String modelName, ReasoningEffort effort) {
    var level = thinkingLevel(modelName, effort);
    level.filter(selected -> !selected.equals(effort.getText()))
        .ifPresent(selected -> Ivy.log().warn(Message.FALLBACK.formatted(modelName, effort,
            "a thinking level of " + selected)));
    return level.map(selected -> GeminiThinkingConfig.builder().thinkingLevel(selected).build());
  }

  public static Optional<String> thinkingLevel(String modelName, ReasoningEffort effort) {
    if (effort == null || !ReasoningEffortResolver.isReasoningEnabled() || noThinking(modelName)) {
      return Optional.empty();
    }
    var selectedEffort = !isKnownModel(modelName) && effort == ReasoningEffort.NONE
        ? ReasoningEffort.LOW
        : effort;
    return Optional.of(switch (selectedEffort) {
      case NONE, MINIMAL -> MINIMUM_LEVEL.getOrDefault(modelName, "minimal");
      case LOW -> "low";
      case MEDIUM -> "medium";
      case HIGH -> "high";
      case XHIGH -> SUPPORTS_XHIGH.contains(modelName) || !isKnownModel(modelName) ? "xhigh" : "high";
    });
  }
}
