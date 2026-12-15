package com.axonivy.utils.smart.workflow.model.utils;

import java.util.Optional;
import java.util.stream.Stream;

public enum KnownOpenAiModel {

  GPT_4O("gpt-4o", Reasoning.UNSUPPORTED),
  GPT_4O_MINI("gpt-4o-mini", Reasoning.UNSUPPORTED),
  GPT_4_1("gpt-4.1", Reasoning.UNSUPPORTED),
  GPT_4_1_MINI("gpt-4.1-mini", Reasoning.UNSUPPORTED),

  GPT_5_1("gpt-5.1", Reasoning.SUPPORTS_NONE),
  GPT_5_2("gpt-5.2", Reasoning.SUPPORTS_NONE),
  GPT_5_4("gpt-5.4", Reasoning.SUPPORTS_NONE),
  GPT_5_5("gpt-5.5", Reasoning.SUPPORTS_NONE),
  GPT_5_6_SOL("gpt-5.6-sol", Reasoning.SUPPORTS_NONE),
  GPT_5_6_TERRA("gpt-5.6-terra", Reasoning.SUPPORTS_NONE),
  GPT_5_6_LUNA("gpt-5.6-luna", Reasoning.SUPPORTS_NONE),

  GPT_6_SOL("gpt-6-sol", Reasoning.SUPPORTS_NONE),
  GPT_6_LUNA("gpt-6-luna", Reasoning.SUPPORTS_NONE),
  GPT_6_1_TERRA("gpt-6.1-terra", Reasoning.SUPPORTS_NONE);

  public enum Reasoning {
    UNSUPPORTED,
    SUPPORTS_NONE
  }

  private final String modelName;
  private final Reasoning reasoning;

  KnownOpenAiModel(String modelName, Reasoning reasoning) {
    this.modelName = modelName;
    this.reasoning = reasoning;
  }

  public String modelName() {
    return modelName;
  }

  public Reasoning reasoning() {
    return reasoning;
  }

  public static Optional<KnownOpenAiModel> find(String modelName) {
    return Stream.of(values())
        .filter(model -> model.modelName.equalsIgnoreCase(modelName))
        .findFirst();
  }

  public static boolean reasons(String modelName) {
    return find(modelName)
        .filter(model -> model.reasoning != Reasoning.UNSUPPORTED)
        .isPresent();
  }
}
