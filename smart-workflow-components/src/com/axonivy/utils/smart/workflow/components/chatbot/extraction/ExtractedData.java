package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

import com.fasterxml.jackson.annotation.JsonInclude;

import ch.ivyteam.ivy.environment.Ivy;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

public final class ExtractedData {

  private static final JsonMapper JSON = JsonMapper.builder()
      .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
      .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_EMPTY))
      .build();

  private ExtractedData() {
  }

  public static String toDisplayJson(Object data) {
    try {
      return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(data);
    } catch (RuntimeException e) {
      Ivy.log().warn("Extracted data cannot be shown as JSON", e);
      return String.valueOf(data);
    }
  }
}
