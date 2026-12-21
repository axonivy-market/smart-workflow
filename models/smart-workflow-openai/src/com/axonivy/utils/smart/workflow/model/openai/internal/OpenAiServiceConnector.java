package com.axonivy.utils.smart.workflow.model.openai.internal;

import static com.axonivy.utils.smart.workflow.model.utils.ModelOptionUtils.resolveTemperature;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;

import com.axonivy.utils.smart.workflow.client.SmartHttpClientBuilderFactory;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.openai.OpenAiChatModelName;
import dev.langchain4j.model.openai.OpenAiResponsesChatModel;

public class OpenAiServiceConnector {

  private static final String DEFAULT_MODEL = OpenAiChatModelName.GPT_4_1_MINI.toString();

  // OpenAI stores no conversation, so reasoning models pass their reasoning back encrypted
  private static final List<String> ENCRYPTED_REASONING = List.of("reasoning.encrypted_content");

  private static final OpenAiReasoningEffortResolver REASONING_EFFORT = new OpenAiReasoningEffortResolver();

  public interface OpenAiConf {
    String PREFIX = "AI.Providers.OpenAI.";
    String BASE_URL = PREFIX + "BaseUrl";
    String API_KEY = PREFIX + "APIKey";
    String DEFAULT_MODEL = PREFIX + "DefaultModel";
    String DEFAULT_EMBEDDING_MODEL = PREFIX + "DefaultEmbeddingModel";
  }

  public static OpenAiResponsesChatModel.Builder buildOpenAiModel() {
    return initBuilder(resolveModelName(DEFAULT_MODEL), null, null, null);
  }

  public static OpenAiResponsesChatModel.Builder buildJsonOpenAiModel() {
    return buildOpenAiModel().strictJsonSchema(true);
  }

  public static OpenAiResponsesChatModel.Builder buildOpenAiModel(ModelOptions options) {
    return initBuilder(resolveModelName(options.modelName()), options.temperature(), options.maxOutputTokens(),
        options.reasoningEffort());
  }

  public static OpenAiResponsesChatModel.Builder buildJsonOpenAiModel(ModelOptions options) {
    return buildOpenAiModel(options).strictJsonSchema(true);
  }

  private static OpenAiResponsesChatModel.Builder initBuilder(String modelName, Double temperature,
      Integer maxOutputTokens, ReasoningEffort reasoningEffort) {
    var model = initBuilder()
        .modelName(modelName)
        .maxOutputTokens(maxOutputTokens);
    var effort = REASONING_EFFORT.resolve(modelName, reasoningEffort);
    effort.ifPresent(model::reasoningEffort);
    boolean reasons = !REASONING_EFFORT.isKnownNonReasoningModel(modelName);
    if (reasons) {
      model.include(ENCRYPTED_REASONING);
    }
    // models do not support a temperature while they reason
    if (!reasons || effort.filter(ReasoningEffort.NONE.getText()::equals).isPresent()) {
      model.temperature(resolveTemperature(temperature));
    }
    return model;
  }

  private static OpenAiResponsesChatModel.Builder initBuilder() {
    var builder = OpenAiResponsesChatModel.builder()
        .httpClientBuilder(new SmartHttpClientBuilderFactory().create())
        .logRequests(true)
        .logResponses(true);
    var baseUrl = Ivy.var().get(OpenAiConf.BASE_URL);
    if (!baseUrl.isBlank()) {
      builder.baseUrl(baseUrl);
    }
    String key = Ivy.var().get(OpenAiConf.API_KEY);
    if (!key.isBlank()) {
      builder.apiKey(key);
    } else {
      builder.customHeaders(Map.of("X-Requested-By", "ivy")); // TODO as pure test variable
    }
    return builder;
  }

  private static String resolveModelName(String modelName) {
    String selected = StringUtils.defaultIfBlank(modelName,
        StringUtils.defaultIfBlank(Ivy.var().get(OpenAiConf.DEFAULT_MODEL), DEFAULT_MODEL));

    validateModel(selected);
    return selected;
  }

  private static void validateModel(String modelName) {
    boolean isKnown = Arrays.stream(OpenAiChatModelName.values()).map(Enum::toString)
        .anyMatch(name -> name.equals(modelName));

    if (!isKnown) {
      String baseUrl = Ivy.var().get(OpenAiConf.BASE_URL);
      if (StringUtils.isNotBlank(baseUrl)) {
        Ivy.log().info("Model '" + modelName
            + "' is not in the OpenAI model list. Continue with custom endpoint '" + baseUrl + "'.");
      } else {
        Ivy.log().warn("The compatibility of model '" + modelName + "' is unknown.");
      }
    }
  }
}
