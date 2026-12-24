package com.axonivy.utils.smart.workflow.model.aura.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import org.glassfish.jersey.client.ClientProperties;
import org.glassfish.jersey.client.RequestEntityProcessing;

import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.client.ClientResponseContext;
import jakarta.ws.rs.client.ClientResponseFilter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Translates Chat Completions messages at the configured inference endpoint only. */
final class DocuWareInferenceFormat implements ClientRequestFilter, ClientResponseFilter {

  private static final String ASYNC_NOT_SUPPORTED =
      "Aura accepted the inference request with HTTP 202; asynchronous inference is not implemented yet.";
  private static final String INVALID_RESPONSE =
      "Aura inference response did not contain a string 'content' field.";
  private static final JsonMapper MAPPER = JsonMapper.shared();

  private final URI endpoint;

  DocuWareInferenceFormat(URI endpoint) {
    this.endpoint = endpoint;
  }

  @Override
  public void filter(ClientRequestContext request) {
    // OAuth token exchanges use the same client and must keep their form payload intact.
    if (endpoint.equals(request.getUri())) {
      if (!(request.getEntity() instanceof String body)) {
        throw new IllegalArgumentException("Aura inference requires a JSON request body.");
      }
      // Send billed inference with a non-repeatable body so the HTTP connector cannot retry it.
      request.setProperty(ClientProperties.REQUEST_ENTITY_PROCESSING, RequestEntityProcessing.CHUNKED);
      request.setEntity(toAuraRequest(body));
    }
  }

  @Override
  public void filter(ClientRequestContext request, ClientResponseContext response) throws IOException {
    if (!endpoint.equals(request.getUri())) {
      return;
    }
    var status = response.getStatus();
    byte[] translated;
    try (var stream = response.getEntityStream()) {
      if (status == 202) {
        throw new IllegalStateException(ASYNC_NOT_SUPPORTED);
      }
      if (status == 200) {
        translated = toOpenAiResponse(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
            .getBytes(StandardCharsets.UTF_8);
      } else {
        // Service diagnostics may contain sensitive data; expose only the status to the SDK.
        translated = ("Aura inference request failed with HTTP " + status).getBytes(StandardCharsets.UTF_8);
      }
    }
    response.getHeaders().remove("Content-Length");
    response.setEntityStream(new ByteArrayInputStream(translated));
  }

  static String toAuraRequest(String openAiRequest) {
    var body = (ObjectNode) MAPPER.readTree(openAiRequest);
    body.remove("model");
    JsonNode format = body.get("response_format");
    if (format != null) {
      if ("text".equals(format.path("type").asString())) {
        body.remove("response_format");
      } else if (!"json_schema".equals(format.path("type").asString()) || !format.has("json_schema")) {
        throw new IllegalArgumentException("Aura structured output requires a JSON schema.");
      }
    }
    JsonNode maxTokens = body.remove("max_tokens");
    if (maxTokens != null) {
      body.set("max_completion_tokens", maxTokens);
    }
    // Ivy owns the conversation memory; never let Aura store or replay turns.
    body.put("use_history", false);
    body.put("stream", false);
    for (JsonNode message : body.path("messages")) {
      joinTextParts((ObjectNode) message);
      toAuraToolCalls((ObjectNode) message);
    }
    return MAPPER.writeValueAsString(body);
  }

  /** OpenAI nests each call under {@code function} with JSON-string arguments; Aura expects them flat as an object. */
  private static void toAuraToolCalls(ObjectNode message) {
    JsonNode calls = message.get("tool_calls");
    if (calls == null || !calls.isArray()) {
      return;
    }
    var auraCalls = MAPPER.createArrayNode();
    for (JsonNode call : calls) {
      JsonNode function = call.path("function");
      auraCalls.addObject()
          .put("id", call.path("id").asString())
          .put("name", function.path("name").asString())
          .set("arguments", MAPPER.readTree(function.path("arguments").asString("{}")));
    }
    message.set("tool_calls", auraCalls);
  }

  /** Aura accepts only string content; OpenAI sends multi-part user messages as an array of parts. */
  private static void joinTextParts(ObjectNode message) {
    JsonNode content = message.get("content");
    if (content == null || content.isNull() || content.isString()) {
      return;
    }
    if (!content.isArray()) {
      throw new IllegalArgumentException("Aura supports only text user messages.");
    }
    var text = new StringBuilder();
    for (JsonNode part : content) {
      if (!"text".equals(part.path("type").asString())) {
        throw new IllegalArgumentException("Aura supports only text user messages.");
      }
      text.append(part.path("text").asString());
    }
    message.put("content", text.toString());
  }

  static String toOpenAiResponse(String auraResponse) {
    JsonNode aura = MAPPER.readTree(auraResponse);
    JsonNode content = aura.get("content");
    if (content == null || !content.isString()) {
      throw new IllegalStateException(INVALID_RESPONSE);
    }
    ObjectNode message = MAPPER.createObjectNode().put("role", "assistant");
    message.set("content", content);
    JsonNode calls = aura.get("tool_calls");
    if (calls != null && calls.isArray() && !calls.isEmpty()) {
      var openAiCalls = message.putArray("tool_calls");
      for (JsonNode call : calls) {
        var openAiCall = openAiCalls.addObject()
            .put("id", call.path("id").asString())
            .put("type", "function");
        openAiCall.putObject("function")
            .put("name", call.path("name").asString())
            .put("arguments", MAPPER.writeValueAsString(call.path("arguments")));
      }
    }
    ObjectNode choice = MAPPER.createObjectNode().put("index", 0);
    choice.set("message", message);
    choice.set("finish_reason", aura.get("finish_reason"));
    ObjectNode openAi = MAPPER.createObjectNode();
    openAi.putArray("choices").add(choice);
    return MAPPER.writeValueAsString(openAi);
  }

}
