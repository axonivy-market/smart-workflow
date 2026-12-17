package com.axonivy.utils.smart.workflow.model.openai.internal;

import java.util.Optional;
import java.util.regex.Pattern;

import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffortResolver;

import ch.ivyteam.ivy.environment.Ivy;

public class OpenAiReasoningEffortResolver implements ReasoningEffortResolver<String> {

  // gpt-5.1, gpt-5.2, gpt-5.4, gpt-5.5, gpt-5.6-sol, gpt-5.6-terra, gpt-5.6-luna,
  // gpt-6-sol, gpt-6-luna, gpt-6.1-terra
  private static final Pattern SUPPORTS_NONE = models(
      "gpt-5\\.[1245]|gpt-5\\.6-(sol|terra|luna)|gpt-6-(sol|luna)|gpt-6\\.1-terra");
  // gpt-6-astra, gpt-6.1-sol, gpt-6.2-sol, gpt-6.2-astra, gpt-6.3-astra
  private static final Pattern ALWAYS_REASONS = models(
      "gpt-6-astra|gpt-6\\.1-sol|gpt-6\\.2-(sol|astra)|gpt-6\\.3-astra");
  // gpt-4o, gpt-4o-mini, gpt-4.1, gpt-4.1-mini
  private static final Pattern NO_REASONING = models("gpt-4o(-mini)?|gpt-4\\.1(-mini)?");

  @Override
  public boolean isKnownNonReasoningModel(String modelName) {
    return NO_REASONING.matcher(modelName).matches();
  }

  @Override
  public boolean isKnownReasoningModel(String modelName) {
    return SUPPORTS_NONE.asMatchPredicate()
        .or(ALWAYS_REASONS.asMatchPredicate())
        .test(modelName);
  }

  @Override
  public Optional<String> toOption(String modelName, ReasoningEffort effort) {
    if (effort == ReasoningEffort.NONE && !SUPPORTS_NONE.matcher(modelName).matches()) {
      var low = ReasoningEffort.LOW.getText();
      Ivy.log().warn(Message.FALLBACK.formatted(modelName, effort, low));
      return Optional.of(low);
    }
    return Optional.of(effort.getText());
  }

  private static Pattern models(String names) {
    return Pattern.compile("(" + names + ")(-\\d{4}-\\d{2}-\\d{2})?", Pattern.CASE_INSENSITIVE);
  }
}
