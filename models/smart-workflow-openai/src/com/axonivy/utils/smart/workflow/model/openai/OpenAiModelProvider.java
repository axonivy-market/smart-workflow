package com.axonivy.utils.smart.workflow.model.openai;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;

import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiResponsesChatRequestParameters;

public class OpenAiModelProvider implements ChatModelProvider {

  public static final String NAME = "OpenAI";
  private static final String FALLBACK_EMBEDDING_MODEL = "text-embedding-3-small";
  private static final List<String> MODELS = List.of("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.2-astra",
      "gpt-6.1-terra", "gpt-6.1-sol", "gpt-6-luna", "gpt-6-sol", "gpt-6-astra", "gpt-5.6-sol", "gpt-5.6-terra",
      "gpt-5.6-luna", "gpt-5.5", "gpt-5.4", "gpt-5.2", "gpt-5.1", "gpt-4.1", "gpt-4.1-mini", "gpt-4o", "gpt-4o-mini");

  public interface InvocationParams {
    String REASONING_EFFORT = "reasoning_effort";
  }

  @Override
  public String name() {
    return NAME;
  }

  @Override
  public ChatModel setup(ModelOptions options) {
    return OpenAiServiceConnector.buildOpenAiModel(options)
        .listeners(options.listeners())
        .build();
  }

  @Override
  public Map<String, Object> invocationParameters(ChatModel model, ModelOptions options) {
    var params = new LinkedHashMap<String, Object>();
    if (model.defaultRequestParameters() instanceof OpenAiResponsesChatRequestParameters openAi
        && openAi.reasoningEffort() != null) {
      params.put(InvocationParams.REASONING_EFFORT, openAi.reasoningEffort());
    }
    return params;
  }

  @Override
  public List<String> models() {
    return MODELS;
  }

  @Override
  public List<String> secretsVars() {
    return List.of(OpenAiConf.API_KEY);
  }

  @Override
  public boolean supportsEmbedding() {
    return true;
  }

  @Override
  public String resolveEmbeddingModelName(EmbeddingModelOptions options) {
    return StringUtils.defaultIfBlank(options.modelName(),
        StringUtils.defaultIfBlank(Ivy.var().get(OpenAiConf.DEFAULT_EMBEDDING_MODEL), FALLBACK_EMBEDDING_MODEL));
  }

  @Override
  public Optional<EmbeddingModel> setupEmbedding(EmbeddingModelOptions options) {
    String modelName = resolveEmbeddingModelName(options);
    String apiKey = resolveApiKey(options.apiKey());

    var builder = OpenAiEmbeddingModel.builder()
        .modelName(modelName)
        .logRequests(true)
        .logResponses(true);

    var baseUrl = Ivy.var().get(OpenAiConf.BASE_URL);
    if (!baseUrl.isBlank()) {
      builder.baseUrl(baseUrl);
    }
    if (!apiKey.isBlank()) {
      builder.apiKey(apiKey);
    }

    return Optional.of(builder.build());
  }

  private String resolveApiKey(String optionsApiKey) {
    if (StringUtils.isNotBlank(optionsApiKey)) {
      return optionsApiKey;
    }
    return Ivy.var().get(OpenAiConf.API_KEY);
  }

}
