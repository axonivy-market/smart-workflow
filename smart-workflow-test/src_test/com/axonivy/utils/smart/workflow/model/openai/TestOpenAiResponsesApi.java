package com.axonivy.utils.smart.workflow.model.openai;

import static com.axonivy.utils.smart.workflow.client.OpenAiTestClient.aiMock;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.test.TestToolUserData;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.test.RestResourceTest;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.output.FinishReason;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestResourceTest
class TestOpenAiResponsesApi {

  private static final BpmProcess TOOL_USER = BpmProcess.name("TestToolUser");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static final String ENCRYPTED = "gAAAAB-encrypted-reasoning";
  private static final String REASONING = """
      { "type": "reasoning", "id": "rs_1", "summary": [], "encrypted_content": "%s" }
      """.formatted(ENCRYPTED);
  private static final String ADD_CALL = """
      { "type": "function_call", "id": "fc_1", "call_id": "call_1", "name": "add",
        "arguments": "{\\"a\\":1984,\\"b\\":41}" }
      """;

  private final List<JsonNode> requests = new ArrayList<>();

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(OpenAiConf.BASE_URL, OpenAiTestClient.localMockApiUrl("responses"));
    fixture.var(OpenAiConf.API_KEY, "");
  }

  @Test
  void reasoning_sentBackWithToolResult(BpmClient client, AppFixture fixture) {
    fixture.var(OpenAiConf.DEFAULT_MODEL, "gpt-5.1");
    MockOpenAI.defineChat(request -> {
      requests.add(request);
      return requests.size() == 1
          ? answer(REASONING, ADD_CALL)
          : answer(message("{\"value\":2025}"));
    });

    TestToolUserData data = client.start().process(TOOL_USER.elementName("math")).execute().data().last();
    assertThat(data.getSum()).isEqualTo(2025);

    assertThat(requests.getFirst().get("include").toString())
        .isEqualTo("[\"reasoning.encrypted_content\"]");
    var input = requests.getLast().get("input");
    assertThat(types(input))
        .as("OpenAI stores nothing, so the reasoning goes back with the tool result")
        .containsExactly("message", "message", "reasoning", "function_call", "function_call_output");
    assertThat(input.get(2).get("encrypted_content").asString()).isEqualTo(ENCRYPTED);
  }

  @Test
  void structuredOutput_sendsJsonSchema(BpmClient client) {
    MockOpenAI.defineChat(request -> {
      requests.add(request);
      return answer(message("""
          {"title":"The Idea","characters":[{"firstName":"Reto","lastName":"Weiss"}]}"""));
    });

    TestToolUserData data = client.start().process(TOOL_USER.elementName("structuredOutputList")).execute()
        .data().last();
    assertThat(data.getStory().getTitle()).isEqualTo("The Idea");

    var format = requests.getFirst().get("text").get("format");
    assertThat(format.get("type").asString()).isEqualTo("json_schema");
    assertThat(format.get("strict").asBoolean())
        .as("not strict, as before with Chat Completions")
        .isFalse();
    assertThat(format.get("schema").get("properties").has("characters")).isTrue();
  }

  @Test
  void textOutput_sendsNoJsonSchema(BpmClient client) {
    MockOpenAI.defineChat(request -> {
      requests.add(request);
      return answer(message("Hello"));
    });

    client.start().process(TOOL_USER.elementName("expandQuery")).execute();
    assertThat(requests.getFirst().has("text")).isFalse();
  }

  // Refusals are not covered: LangChain4j drops the refusal of the Responses API
  // (https://github.com/langchain4j/langchain4j/issues/6799). Handle and test them once the fix is released.
  @ParameterizedTest
  @CsvSource({"max_output_tokens, LENGTH", "content_filter, CONTENT_FILTER"})
  void incomplete_keepsPartialAnswer(String reason, FinishReason finishReason) {
    MockOpenAI.defineChat(_ -> Response.ok("""
        { "status": "incomplete", "incomplete_details": { "reason": "%s" }, "output": [ %s ] }
        """.formatted(reason, message("Once upon a"))).build());

    var response = aiMock().chat(ChatRequest.builder().messages(UserMessage.from("Tell me a story")).build());
    assertThat(response.finishReason()).isEqualTo(finishReason);
    assertThat(response.aiMessage().text()).isEqualTo("Once upon a");
  }

  private static Response answer(String... output) {
    return Response.ok("""
        { "status": "completed", "output": [ %s ] }
        """.formatted(String.join(", ", output))).build();
  }

  private static String message(String text) {
    var message = JSON.createObjectNode()
        .put("type", "message")
        .put("role", "assistant");
    message.putArray("content").addObject()
        .put("type", "output_text")
        .put("text", text);
    return message.toString();
  }

  private static List<String> types(JsonNode input) {
    return input.valueStream().map(item -> item.get("type").asString()).toList();
  }
}
