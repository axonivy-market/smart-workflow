package com.axonivy.utils.smart.workflow.client;

import java.util.Map;

import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.openai.OpenAiResponsesChatModel;

public class OpenAiTestClient {

  public static String localMockApiUrl(String test) {
    return Ivy.rest().client("mockClient").getUri().toASCIIString() + "/" + test;
  }

  public static OpenAiResponsesChatModel aiMock() {
    return OpenAiServiceConnector
        .buildOpenAiModel()
        .customHeaders(Map.of("X-Requested-By", "ivy"))
        .build();
  }

}
