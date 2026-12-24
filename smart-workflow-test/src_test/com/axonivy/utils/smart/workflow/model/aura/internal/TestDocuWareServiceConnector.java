package com.axonivy.utils.smart.workflow.model.aura.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.glassfish.jersey.client.ClientProperties;
import org.glassfish.jersey.client.RequestEntityProcessing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.ai.mock.MockAura;
import com.axonivy.utils.aura.AuraInferenceData;
import com.axonivy.utils.smart.workflow.model.aura.internal.DocuWareServiceConnector.DocuWareConf;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.rest.client.mapper.JsonFeature;
import ch.ivyteam.test.RestResourceTest;
import ch.ivyteam.test.resource.ResourceResponder;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.output.FinishReason;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestResourceTest
class TestDocuWareServiceConnector {

  private static final BpmProcess AURA = BpmProcess.name("TestAuraInference");

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(DocuWareConf.ORG_ID, "test-org");
    fixture.var(DocuWareConf.HOST, "aura.example.invalid");
    fixture.var(DocuWareConf.APP_ID, "test-app");
    fixture.config("RestClients.auraInferenceEndpoint.Url",
        "{ivy.app.baseurl}/api/" + MockAura.PATH_SUFFIX + "/api/v1/test-org/inference");
    fixture.config("RestClients.auraInferenceEndpoint.Features",
        List.of(JsonFeature.class.getName(), MockAura.ClientHeaders.class.getName()));
  }

  @Test
  void joinsMultipartTextAndReturnsTopLevelContent(ResourceResponder responder) {
    MockAura.defineInference(request -> {
      assertThat(request.at("/messages/0/role").asString()).isEqualTo("user");
      assertThat(request.at("/messages/0/content").asString()).isEqualTo("Find Ada Lovelace");
      assertThat(request.has("model")).isFalse();
      assertThat(request.has("max_tokens")).isFalse();
      assertThat(request.path("max_completion_tokens").asInt()).isEqualTo(256);
      assertThat(request.has("response_format")).isFalse();
      assertThat(request.path("use_history").asBoolean()).isFalse();
      assertThat(request.path("temperature").asDouble()).isEqualTo(0.0);
      return responder.send("text-response.json");
    });
    var message = UserMessage.from(TextContent.from("Find "), TextContent.from("Ada Lovelace"));
    var model = DocuWareServiceConnector.buildAuraModel(ModelOptions.builder().maxOutputTokens(256).build());

    var response = model.chat(ChatRequest.builder().messages(message).build());

    assertThat(response.aiMessage().text()).isEqualTo("You are James");
    assertThat(response.finishReason()).isEqualTo(FinishReason.STOP);
  }

  @Test
  void mapsNamedSchemaToTypedIvyProcessData(BpmClient client, ResourceResponder responder) {
    MockAura.defineInference(request -> {
      var format = request.path("response_format");
      assertThat(format.path("type").asString()).isEqualTo("json_schema");
      var schema = format.path("json_schema");
      assertThat(schema.path("name").asString()).isEqualTo("Person");
      assertThat(schema.at("/schema/properties/firstName/type").asString()).isEqualTo("string");
      assertThat(schema.at("/schema/properties/lastName/type").asString()).isEqualTo("string");
      return responder.send("person-response.json");
    });

    AuraInferenceData data = client.start().process(AURA.elementName("structuredOutput")).execute().data().last();

    assertThat(data.getPerson().getFirstName()).isEqualTo("Ada");
    assertThat(data.getPerson().getLastName()).isEqualTo("Lovelace");
  }

  @Test
  void keepsResultIdsWhenSameToolResultsArriveInReverseOrder(ResourceResponder responder) {
    var requests = new CopyOnWriteArrayList<JsonNode>();
    MockAura.defineInference(request -> {
      requests.add(request);
      return requests.size() == 1 ? responder.send("two-tool-calls.json") : responder.send("text-response.json");
    });
    var model = DocuWareServiceConnector.buildAuraModel(ModelOptions.builder().hasTools(true).build());
    var whoami = ToolSpecification.builder().name("whoami").description("Current user").build();
    var question = UserMessage.from("Who am I?");

    var first = model.chat(ChatRequest.builder().messages(question).toolSpecifications(whoami).build());
    var calls = first.aiMessage().toolExecutionRequests();
    assertThat(calls).hasSize(2);
    assertThat(calls.get(0).id()).isEqualTo("call-A");
    assertThat(calls.get(0).name()).isEqualTo("whoami");
    assertThat(calls.get(0).arguments()).isEqualTo("{\"label\":\"A\"}");
    assertThat(calls.get(1).id()).isEqualTo("call-B");

    var answer = model.chat(ChatRequest.builder()
        .messages(question, first.aiMessage(), ToolExecutionResultMessage.from(calls.get(1), "Grace"),
            ToolExecutionResultMessage.from(calls.get(0), "Ada"))
        .toolSpecifications(whoami)
        .build());

    assertThat(answer.aiMessage().text()).isEqualTo("You are James");
    assertThat(requests).hasSize(2);
    assertThat(requests.getFirst().at("/tools/0/function/name").asString()).isEqualTo("whoami");
    var replay = requests.getLast();
    assertThat(replay.at("/messages/1/tool_calls/0/id").asString()).isEqualTo("call-A");
    assertThat(replay.at("/messages/1/tool_calls/0/arguments/label").asString()).isEqualTo("A");
    assertThat(replay.at("/messages/1/tool_calls/1/id").asString()).isEqualTo("call-B");
    assertThat(replay.at("/messages/1/tool_calls/1/arguments/label").asString()).isEqualTo("B");
    assertToolResult(replay.at("/messages/2"), "call-B", "Grace");
    assertToolResult(replay.at("/messages/3"), "call-A", "Ada");
  }

  @ParameterizedTest
  @ValueSource(booleans = { false, true })
  void mapsIvyToolResultWithAndWithoutStructuredOutput(boolean structured, BpmClient client,
      ResourceResponder responder) {
    Ivy.session().loginSessionUser("James", "secret");
    var requests = new CopyOnWriteArrayList<JsonNode>();
    MockAura.defineInference(request -> {
      requests.add(request);
      if (requests.size() == 1) {
        return responder.send("whoami-call.json");
      }
      return responder.send(structured ? "whoami-person-response.json" : "text-response.json");
    });

    AuraInferenceData data = client.start()
        .process(AURA.elementName(structured ? "whoamiPerson" : "whoami"))
        .as().session(Ivy.session()).execute().data().last();

    assertThat(requests).hasSize(2);
    assertThat(requests).noneMatch(request -> request.has("response_format"));
    assertThat(requests.getFirst().at("/tools/0/function/name").asString()).isEqualTo("whoami");
    var messages = requests.getLast().path("messages");
    var result = messages.get(messages.size() - 1);
    assertThat(result.path("role").asString()).isEqualTo("tool");
    assertThat(result.path("tool_call_id").asString()).isEqualTo("call-1");
    assertThat(JsonMapper.shared().readTree(result.path("content").asString()).at("/person/firstName").asString())
        .isEqualTo("James");
    if (structured) {
      assertThat(requests.getFirst().at("/messages/1/content").asString()).contains("firstName", "lastName");
      assertThat(data.getPerson().getFirstName()).isEqualTo("James");
    } else {
      assertThat(data.getResult()).isEqualTo("You are James");
    }
  }

  @Test
  void rejectsNonTextBeforeSendingInference() {
    var calls = new AtomicInteger();
    MockAura.defineInference(_ -> {
      calls.incrementAndGet();
      return Response.serverError().build();
    });
    var message = UserMessage.from(ImageContent.from("https://example.invalid/image.png"));
    var model = DocuWareServiceConnector.buildAuraModel(ModelOptions.builder().build());

    assertThatThrownBy(() -> model.chat(ChatRequest.builder().messages(message).build()))
        .hasStackTraceContaining("text");
    assertThat(calls).hasValue(0);
  }

  @Test
  void queuedInferenceIsRejected(ResourceResponder responder) {
    MockAura.defineInference(_ -> Response.accepted(responder.load("queued-response.json"))
        .header("Retry-After", "1").build());

    assertThatThrownBy(() -> DocuWareServiceConnector.buildAuraModel(ModelOptions.builder().build()).chat("hello"))
        .hasStackTraceContaining("HTTP 202");
  }

  @ParameterizedTest
  @ValueSource(ints = { 429, 503 })
  void failedInferenceIsNotRetried(int status, AppFixture fixture) {
    fixture.config("RestClients.auraInferenceEndpoint.Properties." + ClientProperties.REQUEST_ENTITY_PROCESSING,
        RequestEntityProcessing.BUFFERED.name());
    var calls = new AtomicInteger();
    MockAura.defineInference(_ -> {
      calls.incrementAndGet();
      return Response.status(status).header("Retry-After", "0").build();
    });

    assertThatThrownBy(() -> DocuWareServiceConnector.buildAuraModel(ModelOptions.builder().build()).chat("hello"))
        .hasStackTraceContaining(String.valueOf(status));
    assertThat(calls).hasValue(1);
  }

  private static void assertToolResult(JsonNode result, String id, String content) {
    assertThat(result.path("role").asString()).isEqualTo("tool");
    assertThat(result.path("tool_call_id").asString()).isEqualTo(id);
    assertThat(result.path("content").asString()).isEqualTo(content);
  }
}
