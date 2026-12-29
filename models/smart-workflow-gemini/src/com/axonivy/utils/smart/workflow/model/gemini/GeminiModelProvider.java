package com.axonivy.utils.smart.workflow.model.gemini;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.axonivy.utils.smart.workflow.model.gemini.internal.GeminiReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.gemini.internal.GeminiServiceConnector;
import com.axonivy.utils.smart.workflow.model.gemini.internal.GeminiServiceConnector.GeminiConf;
import com.axonivy.utils.smart.workflow.model.gemini.internal.enums.GoogleAiGeminiChatModelName;
import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;

public class GeminiModelProvider implements ChatModelProvider {

  public static String NAME = "Gemini";

  public interface InvocationParams {
    String THINKING_LEVEL = "thinkingLevel";
  }

  @Override
  public String name() {
    return NAME;
  }

  @Override
  public ChatModel setup(ModelOptions options) {
    var builder = GeminiServiceConnector.buildGeminiModel(options);
    if (options.structuredOutput()) {
      builder.supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
    }
    builder.listeners(options.listeners());
    return builder.build();
  }

  @Override
  public Map<String, Object> invocationParameters(ChatModel model, ModelOptions options) {
    var modelName = model.defaultRequestParameters().modelName();
    return GeminiReasoningEffortResolver.thinkingLevel(modelName, options.reasoningEffort())
        .<Map<String, Object>>map(level -> Map.of(InvocationParams.THINKING_LEVEL, level))
        .orElse(Map.of());
  }

  @Override
  public List<String> models() {
    return Stream.of(GoogleAiGeminiChatModelName.values())
        .map(GoogleAiGeminiChatModelName::toString)
        .toList();
  }

  @Override
  public List<String> secretsVars() {
    return List.of(GeminiConf.API_KEY);
  }

}
