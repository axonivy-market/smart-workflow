package com.axonivy.utils.smart.workflow.model.ollama;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;

import com.axonivy.utils.smart.workflow.model.ollama.internal.OllamaServiceConnector;
import com.axonivy.utils.smart.workflow.model.ollama.internal.OllamaServiceConnector.OllamaConf;
import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.ollama.OllamaChatRequestParameters;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;

public class OllamaModelProvider implements ChatModelProvider {

  public static final String NAME = "Ollama";

  public interface InvocationParams {
    String THINK = "think";
  }

  @Override
  public ChatModel setup(ModelOptions options) {
    var builder = OllamaServiceConnector.buildChatModel(options);
    if (options.structuredOutput() && !options.hasTools()) {
      builder.supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
    }
    builder.listeners(options.listeners());
    return builder.build();
  }

  @Override
  public Map<String, Object> invocationParameters(ChatModel model, ModelOptions options) {
    if (model.defaultRequestParameters() instanceof OllamaChatRequestParameters params && params.think() != null) {
      return Map.of(InvocationParams.THINK, params.think());
    }
    return Map.of();
  }

  @Override
  public String name() {
    return NAME;
  }

  @Override
  public List<String> models() {
    return List.of();
  }

  @Override
  public List<String> secretsVars() {
    return List.of();
  }

  @Override
  public boolean supportsEmbedding() {
    return true;
  }

  @Override
  public String resolveEmbeddingModelName(EmbeddingModelOptions options) {
    return StringUtils.defaultIfBlank(options.modelName(),
        StringUtils.defaultIfBlank(Ivy.var().get(OllamaConf.DEFAULT_EMBEDDING_MODEL), "nomic-embed-text"));
  }

  @Override
  public Optional<EmbeddingModel> setupEmbedding(EmbeddingModelOptions options) {
    String modelName = resolveEmbeddingModelName(options);
    var builder = OllamaEmbeddingModel.builder()
        .httpClientBuilder(OllamaServiceConnector.httpClientBuilder())
        .baseUrl(OllamaServiceConnector.baseUrl())
        .modelName(modelName)
        .timeout(OllamaServiceConnector.timeout())
        .logRequests(true)
        .logResponses(true);
    return Optional.of(builder.build());
  }
}
