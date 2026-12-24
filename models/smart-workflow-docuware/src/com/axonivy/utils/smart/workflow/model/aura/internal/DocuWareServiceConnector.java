package com.axonivy.utils.smart.workflow.model.aura.internal;

import static com.axonivy.utils.smart.workflow.model.utils.ModelOptionUtils.resolveMaxOutputTokens;
import static com.axonivy.utils.smart.workflow.model.utils.ModelOptionUtils.resolveTemperature;

import org.apache.commons.lang3.StringUtils;

import com.axonivy.utils.smart.workflow.client.SmartHttpClientBuilder;
import com.axonivy.utils.smart.workflow.model.aura.DocuWareModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiChatModel;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.WebTarget;

public class DocuWareServiceConnector {

  private static final String AURA_INFERENCE_CLIENT = "auraInferenceEndpoint";

  public interface DocuWareConf {
    String PREFIX = "AI.Providers.DocuWare.";
    String ORG_ID = PREFIX + "OrgId";
    String HOST = PREFIX + "Host";
    String APP_ID = PREFIX + "AppId";
  }

  public static OpenAiChatModel buildAuraModel(ModelOptions options) {
    requireConfigured(DocuWareConf.ORG_ID);
    requireConfigured(DocuWareConf.HOST);
    requireConfigured(DocuWareConf.APP_ID);
    var target = Ivy.rest().client(AURA_INFERENCE_CLIENT)
        .resolveTemplate("host", Ivy.var().get(DocuWareConf.HOST))
        .resolveTemplate("orgId", Ivy.var().get(DocuWareConf.ORG_ID));
    return buildAuraModel(options, target);
  }

  static OpenAiChatModel buildAuraModel(ModelOptions options, WebTarget target) {
    // Derive a target before changing its configuration; the OAuth client is also used for token requests.
    var inference = target.path("")
        .register(new DocuWareInferenceFormat(target.getUri()), Priorities.AUTHENTICATION - 1);
    var builder = OpenAiChatModel.builder()
        .httpClientBuilder(new SmartHttpClientBuilder(inference))
        .baseUrl(target.getUri().toString())
        // Inference calls are billed in Aura Credits.
        .maxRetries(0)
        .listeners(options.listeners())
        .defaultRequestParameters(ChatRequestParameters.builder()
            .modelName(DocuWareModelProvider.MODEL)
            .temperature(resolveTemperature(options.temperature()))
            .maxOutputTokens(resolveMaxOutputTokens(options.maxOutputTokens()))
            .build());
    // With tools enabled, use LangChain4j's JSON prompt fallback rather than combining tools and response_format.
    if (options.structuredOutput() && !options.hasTools()) {
      builder.supportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
    }
    return builder.build();
  }

  private static void requireConfigured(String variable) {
    if (StringUtils.isBlank(Ivy.var().get(variable))) {
      throw new IllegalArgumentException("Configure " + variable + " before calling Aura");
    }
  }
}
