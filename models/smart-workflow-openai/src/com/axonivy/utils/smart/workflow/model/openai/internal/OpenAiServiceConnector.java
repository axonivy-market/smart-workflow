package com.axonivy.utils.smart.workflow.model.openai.internal;

import static com.axonivy.utils.smart.workflow.model.utils.ModelOptionUtils.DEFAULT_TEMPERATURE;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;

import com.axonivy.utils.smart.workflow.client.SmartHttpClientBuilderFactory;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel.OpenAiChatModelBuilder;
import dev.langchain4j.model.openai.OpenAiChatModelName;

public class OpenAiServiceConnector {

  // Temporary model name and temperature for GPT-5. Will remove once LangChain4j
  // fully support GPT-5
  private static final String GPT_5 = "gpt-5";
  private static final int DEFAULT_TEMPERATURE_GPT_5 = 1;

  private static final String DEFAULT_MODEL = OpenAiChatModelName.GPT_4_1_MINI.toString();

  private static final OpenAiReasoningEffortResolver REASONING_EFFORT = new OpenAiReasoningEffortResolver();

  public interface OpenAiConf {
    String PREFIX = "AI.Providers.OpenAI.";
    String BASE_URL = PREFIX + "BaseUrl";
    String API_KEY = PREFIX + "APIKey";
    String DEFAULT_MODEL = PREFIX + "DefaultModel";
    String DEFAULT_EMBEDDING_MODEL = PREFIX + "DefaultEmbeddingModel";
  }

  public static OpenAiChatModelBuilder buildOpenAiModel() {
    return initBuilder(resolveModelName(DEFAULT_MODEL), null, null, null);
  }

  public static OpenAiChatModelBuilder buildJsonOpenAiModel() {
    return initBuilder(resolveModelName(DEFAULT_MODEL), null, null, null)
        .supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA)
        .strictJsonSchema(true);
  }

  public static OpenAiChatModelBuilder buildOpenAiModel(ModelOptions options) {
    return initBuilder(resolveModelName(options.modelName()), options.temperature(), options.maxOutputTokens(),
        options.reasoningEffort());
  }

  public static OpenAiChatModelBuilder buildJsonOpenAiModel(ModelOptions options) {
    return initBuilder(resolveModelName(options.modelName()), options.temperature(), options.maxOutputTokens(),
        options.reasoningEffort())
        .supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA)
        .strictJsonSchema(true);
  }

  private static OpenAiChatModelBuilder initBuilder(String modelName, Double temperature, Integer maxOutputTokens,
      ReasoningEffort reasoningEffort) {
    OpenAiChatModelBuilder model = initBuilder();

    var request = ChatRequestParameters.builder()
        .modelName(modelName);
    var effort = REASONING_EFFORT.resolve(modelName, reasoningEffort);
    effort.ifPresent(model::reasoningEffort);
    if (effort.isPresent() || REASONING_EFFORT.isKnownReasoningModel(modelName)) {
      // reasoning models do not support max_tokens, even without an effort
      model.maxCompletionTokens(maxOutputTokens);
    } else {
      request.maxOutputTokens(maxOutputTokens);
    }
    // models do not support a temperature while they reason
    if (effort.filter(value -> !ReasoningEffort.NONE.getText().equals(value)).isEmpty()) {
      temperature(modelName, temperature)
          .ifPresent(request::temperature);
    }

    model.defaultRequestParameters(request.build());

    return model;
  }

  private static Optional<Double> temperature(String modelName, Double temperature) {
    if (modelName.startsWith("o")) {
      // Only set temperature if not using the "o" series
      return Optional.empty();
    }
    if (Strings.CI.startsWith(modelName, GPT_5)) {
      return Optional.of(Double.valueOf(DEFAULT_TEMPERATURE_GPT_5));
    }

    return Optional.of(temperature == null ? DEFAULT_TEMPERATURE : temperature);
  }

  private static OpenAiChatModelBuilder initBuilder() {
    OpenAiChatModelBuilder builder = OpenAiChatModel.builder()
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
