package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

public final class ExtractedData {

  static final int MAX_LENGTH = 50_000;

  private static final String TRUNCATED = "...";

  private static final JsonMapper JSON = JsonMapper.builder()
      .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
      .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_EMPTY))
      .build();

  private ExtractedData() {
  }

  public static String toDisplayJson(Object data) {
    String json;
    try {
      json = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(data);
    } catch (RuntimeException e) {
      json = String.valueOf(data);
    }
    return json.length() <= MAX_LENGTH ? json : json.substring(0, MAX_LENGTH) + TRUNCATED;
  }
}
