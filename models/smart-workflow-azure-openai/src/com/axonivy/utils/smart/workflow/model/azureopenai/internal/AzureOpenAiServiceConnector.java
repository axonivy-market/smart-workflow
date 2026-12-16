package com.axonivy.utils.smart.workflow.model.azureopenai.internal;

import static com.axonivy.utils.smart.workflow.model.utils.ModelOptionUtils.DEFAULT_TEMPERATURE;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.client.SmartAzureHttpClientProvider;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.utils.VariableUtils;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.azure.core.http.policy.ExponentialBackoff;
import com.azure.core.http.policy.ExponentialBackoffOptions;
import com.azure.core.http.policy.RetryOptions;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.azure.AzureOpenAiChatModel;
import dev.langchain4j.model.chat.request.ChatRequestParameters;

public class AzureOpenAiServiceConnector {

  // Temporary model name and temperature for GPT-5. Will remove once LangChain4j
  // fully support GPT-5
  private static final String GPT_5 = "gpt-5";
  private static final int DEFAULT_TEMPERATURE_GPT_5 = 1;

  public static RetryOptions retryOptions() {
    var options = new ExponentialBackoffOptions().setMaxRetries(2);
    var standard = new ExponentialBackoff(options);
    return new RetryOptions(options).setShouldRetryCondition(condition ->
        !(condition.getThrowable() instanceof CircuitBreakerOpenException) && standard.shouldRetryCondition(condition));
  }

  public static AzureOpenAiChatModel.Builder buildOpenAiModel(ModelOptions options) {
    String deploymentName = StringUtils.defaultIfBlank(options.modelName(),
        Ivy.var().get(AzureOpenAiConf.DEFAULT_DEPLOYMENT));
    String endpoint = StringUtils.stripEnd(Ivy.var().get(AzureOpenAiConf.ENDPOINT), "/");
    var builder = AzureOpenAiChatModel.builder()
        .endpoint(endpoint)
        .retryOptions(retryOptions())
        .httpClientProvider(new SmartAzureHttpClientProvider())
        .logRequestsAndResponses(true);

    // TODO as pure test variable
    if (StringUtils.isBlank(deploymentName)) {
      return builder
          .customHeaders(Map.of("X-Requested-By", "ivy"))
          .deploymentName("test")
          .apiKey("test");
    }

    var deployment = VariableUtils.getDeploymentByName(deploymentName);
    if (Objects.isNull(deployment) || StringUtils.isBlank(endpoint)) {
      return null;
    }

    builder
        .deploymentName(deployment.getName())
        .apiKey(deployment.getApiKey());
    var request = ChatRequestParameters.builder()
        .modelName(deployment.getModel());
    temperature(deployment.getModel(), options.temperature())
        .ifPresent(request::temperature);
    Optional.ofNullable(options.maxOutputTokens())
        .ifPresent(request::maxOutputTokens);

    builder.defaultRequestParameters(request.build());

    return builder;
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
}
