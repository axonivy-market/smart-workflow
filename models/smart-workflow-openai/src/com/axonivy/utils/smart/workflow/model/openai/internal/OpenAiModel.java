package com.axonivy.utils.smart.workflow.model.openai.internal;

import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;

public enum OpenAiModel {

  GPT_6_3_ASTRA("gpt-6.3-astra", ReasoningEffort.LOW),
  GPT_6_2_SOL("gpt-6.2-sol", ReasoningEffort.LOW),
  GPT_6_2_ASTRA("gpt-6.2-astra", ReasoningEffort.LOW),
  GPT_6_1_TERRA("gpt-6.1-terra", ReasoningEffort.NONE),
  GPT_6_1_SOL("gpt-6.1-sol", ReasoningEffort.LOW),
  GPT_6_LUNA("gpt-6-luna", ReasoningEffort.NONE),
  GPT_6_SOL("gpt-6-sol", ReasoningEffort.NONE),
  GPT_6_ASTRA("gpt-6-astra", ReasoningEffort.LOW),
  GPT_5_6_SOL("gpt-5.6-sol", ReasoningEffort.NONE),
  GPT_5_6_TERRA("gpt-5.6-terra", ReasoningEffort.NONE),
  GPT_5_6_LUNA("gpt-5.6-luna", ReasoningEffort.NONE),
  GPT_5_5("gpt-5.5", ReasoningEffort.NONE),
  GPT_5_4("gpt-5.4", ReasoningEffort.NONE),
  GPT_5_2("gpt-5.2", ReasoningEffort.NONE),

  // deprecated, shut down on 1 April 2027
  GPT_5_1("gpt-5.1", ReasoningEffort.NONE),

  // deprecated, shut down on 14 January 2027
  GPT_4_1("gpt-4.1", null),
  GPT_4_1_MINI("gpt-4.1-mini", null),
  GPT_4O("gpt-4o", null),
  GPT_4O_MINI("gpt-4o-mini", null);

  // the date suffix of a snapshot, e.g. -2025-11-13 in gpt-5.1-2025-11-13
  private static final Pattern SNAPSHOT = Pattern.compile("-\\d{4}-\\d{2}-\\d{2}$");

  private final String modelName;
  private final ReasoningEffort lowestEffort;

  OpenAiModel(String modelName, ReasoningEffort lowestEffort) {
    this.modelName = modelName;
    this.lowestEffort = lowestEffort;
  }

  public String modelName() {
    return modelName;
  }

  public Optional<ReasoningEffort> lowestEffort() {
    return Optional.ofNullable(lowestEffort);
  }

  public static Optional<OpenAiModel> find(String modelName) {
    if (modelName == null) {
      return Optional.empty();
    }
    var name = SNAPSHOT.matcher(modelName).replaceFirst("");
    return Stream.of(values())
        .filter(model -> model.modelName.equalsIgnoreCase(name))
        .findFirst();
  }
}
