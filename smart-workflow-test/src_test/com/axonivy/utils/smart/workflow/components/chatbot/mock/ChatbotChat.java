package com.axonivy.utils.smart.workflow.components.chatbot.mock;

import java.util.ArrayList;
import java.util.List;

import com.axonivy.utils.ai.mock.MockOpenAI;

import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Answers chat completions with fixed assistant texts and records the received requests.
 */
public class ChatbotChat {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final List<String> answers;
  private final List<JsonNode> requests = new ArrayList<>();

  private ChatbotChat(List<String> answers) {
    this.answers = answers;
  }

  /**
   * @param answers the answers to the requests, in their order; the last one answers all further requests
   */
  public static ChatbotChat answering(String... answers) {
    var chat = new ChatbotChat(List.of(answers));
    MockOpenAI.defineChat(chat::respond);
    return chat;
  }

  public List<JsonNode> requests() {
    return requests;
  }

  /**
   * @return the content of the last user message the AI received
   */
  public String lastUserMessage() {
    return lastUserContent().asString();
  }

  /**
   * @return the content of the last user message the AI received: a text, or the parts of a message with a file
   */
  public JsonNode lastUserContent() {
    return lastMessage("user");
  }

  public String lastSystemMessage() {
    return lastMessage("system").asString();
  }

  private JsonNode lastMessage(String role) {
    var messages = requests.getLast().get("messages");
    for (int i = messages.size() - 1; i >= 0; i--) {
      if (role.equals(messages.get(i).get("role").asString())) {
        return messages.get(i).get("content");
      }
    }
    throw new IllegalStateException("No " + role + " message in request: " + requests.getLast());
  }

  private Response respond(JsonNode request) {
    requests.add(request);
    String answer = answers.get(Math.min(requests.size(), answers.size()) - 1);
    return Response.ok(completion(answer).toString()).build();
  }

  private static ObjectNode completion(String content) {
    ObjectNode response = JSON.createObjectNode()
        .put("id", "chatcmpl-chatbot")
        .put("object", "chat.completion")
        .put("created", 1755166389)
        .put("model", "gpt-4.1-mini");
    ObjectNode choice = response.putArray("choices").addObject()
        .put("index", 0)
        .put("finish_reason", "stop");
    choice.putObject("message")
        .put("role", "assistant")
        .put("content", content);
    response.putObject("usage")
        .put("prompt_tokens", 20)
        .put("completion_tokens", 10)
        .put("total_tokens", 30);
    return response;
  }
}
