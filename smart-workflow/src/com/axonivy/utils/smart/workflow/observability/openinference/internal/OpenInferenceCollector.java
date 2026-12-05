package com.axonivy.utils.smart.workflow.observability.openinference.internal;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.arize.semconv.trace.SemanticConventions;
import com.arize.semconv.trace.SemanticConventions.LLMProvider;
import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.observability.AiListeners.AiProvider;
import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.observability.api.event.AiServiceRequestIssuedEvent;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

public class OpenInferenceCollector {

  public static final ObjectMapper objectMapper = new ObjectMapper();
  public static final ObjectMapper toolParamMapper = JsonMapper
      .builderWithJackson2Defaults()
      .changeDefaultVisibility(visibility -> visibility
          .withFieldVisibility(Visibility.ANY))
      .build();

  private final Map<String, Object> attributes = new LinkedHashMap<>();

  private final String provider;
  private final String model;
  private final ChatModelProvider impl;

  private boolean hideInput = false;
  private boolean hideOutput = false;

  public OpenInferenceCollector(AiProvider provider) {
    this.provider = toOpenInferenceProvider(provider.name());
    this.model = provider.model();
    this.impl = provider.impl();
  }

  private static String toOpenInferenceProvider(String provider) {
    var lower = provider.toLowerCase();
    if (lower.startsWith("azure")) { // our azure_openai is incompatible
      return SemanticConventions.LLMProvider.AZURE.getValue();
    }
    return Stream.of(SemanticConventions.LLMProvider.values())
        .map(LLMProvider::getValue)
        .filter(v -> Objects.equals(lower, v)).findFirst()
        .orElseGet(() -> lower);
  }

  public OpenInferenceCollector hideInputMessages(boolean hide) {
    this.hideInput = hide;
    return this;
  }

  public OpenInferenceCollector hideOutputMessages(boolean hide) {
    this.hideOutput = hide;
    return this;
  }

  public Map<String, Object> getAttributes() {
    return Collections.unmodifiableMap(attributes);
  }

  public static String textOf(UserMessage msg) {
    return msg.contents().stream()
        .map(c -> c instanceof TextContent tc ? tc.text() : "[" + contentLabel(c) + "]")
        .collect(Collectors.joining(" "));
  }

  private static String contentLabel(Object content) {
    return content.getClass().getSimpleName()
        .replaceAll("(?i)(File)?Content$", "")
        .toLowerCase();
  }

  public static String resolveContent(AiMessage aiMessage) {
    if (aiMessage.text() != null) {
      return aiMessage.text();
    }
    if (aiMessage.hasToolExecutionRequests()) {
      return aiMessage.toolExecutionRequests().stream()
          .map(ToolExecutionRequest::name)
          .collect(Collectors.joining(", ", "[tool calls: ", "]"));
    }
    return null;
  }

  public void onRequest(AiServiceRequestIssuedEvent event) {
    attributes.putAll(new RequestRecorder(provider, model, impl).handleRequest(event, hideInput));
  }

  public void onResponse(ChatResponse response) {
    attributes.putAll(new ResponseRecorder().handleResponse(response, hideOutput));
  }
}
