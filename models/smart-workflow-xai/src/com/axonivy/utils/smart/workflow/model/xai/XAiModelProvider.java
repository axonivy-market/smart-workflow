package com.axonivy.utils.smart.workflow.model.xai;

import static com.axonivy.utils.smart.workflow.model.xai.internal.XAiServiceConnector.SUPPORTED_MODELS;

import java.util.List;
import java.util.Map;

import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.xai.internal.XAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.xai.internal.XAiServiceConnector.XAiConf;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;

public class XAiModelProvider implements ChatModelProvider {

  public static final String NAME = "xAI";

  public interface InvocationParams {
    String REASONING_EFFORT = "reasoning_effort";
  }

  @Override
  public String name() {
    return NAME;
  }

  @Override
  public ChatModel setup(ModelOptions options) {
    var builder = XAiServiceConnector.buildOpenAiModel(options);
    if (options.structuredOutput()) {
      builder.supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
      builder.strictJsonSchema(true);
      builder.responseFormat("json_schema");
    }
    builder.listeners(options.listeners());
    return builder.build();
  }

  @Override
  public Map<String, Object> invocationParameters(ChatModel model, ModelOptions options) {
    if (model.defaultRequestParameters() instanceof OpenAiChatRequestParameters params
        && params.reasoningEffort() != null) {
      return Map.of(InvocationParams.REASONING_EFFORT, params.reasoningEffort());
    }
    return Map.of();
  }

  @Override
  public List<String> models() {
    return SUPPORTED_MODELS;
  }

  @Override
  public List<String> secretsVars() {
    return List.of(XAiConf.API_KEY);
  }

}
