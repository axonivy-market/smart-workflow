package com.axonivy.utils.smart.workflow.components.chatbot.mock;

import java.util.ArrayList;
import java.util.List;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.guardrails.GuardrailCollector;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;

import ch.ivyteam.ivy.environment.AppFixture;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public class ChatbotChat {

  public static final String CIRCUIT_BREAKER_ENABLED = "AI.CircuitBreaker.Enabled";

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final List<String> answers;
  private final List<JsonNode> requests = new ArrayList<>();

  private ChatbotChat(List<String> answers) {
    this.answers = answers;
  }

  public static void useMockAi(AppFixture fixture, String mockName) {
    fixture.var(OpenAiConf.BASE_URL, OpenAiTestClient.localMockApiUrl(mockName));
    fixture.var(OpenAiConf.API_KEY, "");
    fixture.var(GuardrailCollector.DEFAULT_INPUT_GUARDRAILS, "");
    fixture.var(GuardrailCollector.DEFAULT_OUTPUT_GUARDRAILS, "");
    fixture.var(CIRCUIT_BREAKER_ENABLED, "false");
  }

  public static ChatbotChat answering(String... answers) {
    var chat = new ChatbotChat(List.of(answers));
    MockOpenAI.defineChat(chat::respond);
    return chat;
  }

  public List<JsonNode> requests() {
    return requests;
  }

  public String lastUserMessage() {
    return lastUserContent().get(0).get("text").asString();
  }

  public JsonNode lastUserContent() {
    return lastMessage("user");
  }

  public String lastSystemMessage() {
    return lastMessage("system").get(0).get("text").asString();
  }

  private JsonNode lastMessage(String role) {
    var input = requests.getLast().get("input");
    for (int i = input.size() - 1; i >= 0; i--) {
      if (role.equals(input.get(i).path("role").asString())) {
        return input.get(i).get("content");
      }
    }
    throw new IllegalStateException("No " + role + " message in request: " + requests.getLast());
  }

  private Response respond(JsonNode request) {
    requests.add(request);
    String answer = answers.get(Math.min(requests.size(), answers.size()) - 1);
    return Response.ok(response(answer).toString()).build();
  }

  public static ObjectNode response(String text) {
    ObjectNode response = JSON.createObjectNode()
        .put("id", "resp_chatbot")
        .put("object", "response")
        .put("created_at", 1755166389)
        .put("status", "completed")
        .put("model", "gpt-4.1-mini");
    response.putArray("output").addObject()
        .put("type", "message")
        .put("role", "assistant")
        .putArray("content").addObject()
        .put("type", "output_text")
        .put("text", text);
    response.putObject("usage")
        .put("input_tokens", 20)
        .put("output_tokens", 10)
        .put("total_tokens", 30);
    return response;
  }
}
