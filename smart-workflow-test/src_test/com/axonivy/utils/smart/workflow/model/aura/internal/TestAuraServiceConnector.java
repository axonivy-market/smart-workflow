package com.axonivy.utils.smart.workflow.model.aura.internal;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.ai.mock.MockAura;
import com.axonivy.utils.aura.AuraInferenceData;
import com.axonivy.utils.smart.workflow.model.aura.internal.AuraServiceConnector.DocuWareConf;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.sun.net.httpserver.HttpServer;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.rest.client.mapper.JsonFeature;
import ch.ivyteam.test.RestResourceTest;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestResourceTest
class TestAuraServiceConnector {

  @Test
  void postsAuraInferenceRequestAndReturnsTopLevelContent() {
    MockAura.defineInference(request -> {
      assertThat(request.get("messages").get(0).get("role").asString()).isEqualTo("user");
      assertThat(request.get("messages").get(0).get("content").asString()).isEqualTo("hello test");
      assertThat(request.has("model")).isFalse();
      assertThat(request.has("response_format")).isFalse();
      assertThat(request.get("stream").asBoolean()).isFalse();
      assertThat(request.get("use_history").asBoolean()).isFalse();
      assertThat(request.get("temperature").asDouble()).isEqualTo(0.0);
      return Response.ok("{\"content\":\"Aura response\"}").type("application/json").build();
    });

    ClientRequestFilter mockCsrfHeader = request -> request.getHeaders().putSingle("X-Requested-By", "ivy");
    var target = Ivy.rest().client("auraMockClient")
        .register(mockCsrfHeader)
        .path("api/v1/test-org/inference");
    var model = AuraServiceConnector.buildAuraModel(ModelOptions.builder().build(), target);

    var response = model.chat(ChatRequest.builder().messages(UserMessage.from("hello test")).build());

    assertThat(response.aiMessage().text()).isEqualTo("Aura response");
  }

  @Test
  void mapsAuraStructuredOutputToTypedProcessData(AppFixture fixture, BpmClient client) throws IOException {
    var request = new AtomicReference<JsonNode>();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/inference", exchange -> {
      try (exchange) {
        request.set(JsonMapper.shared().readTree(exchange.getRequestBody()));
        byte[] response = "{\"content\":\"{\\\"firstName\\\":\\\"Ada\\\",\\\"lastName\\\":\\\"Lovelace\\\"}\"}".getBytes(UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
      }
    });
    server.start();
    try {
      fixture.var(DocuWareConf.ORG_ID, "test-org");
      fixture.var(DocuWareConf.HOST, "aura.example.invalid");
      fixture.var(DocuWareConf.APP_ID, "test-app");
      // This fixture exercises inference and mapping without a DocuWare sign-in.
      fixture.config("RestClients.auraInferenceEndpoint.Url",
          "http://127.0.0.1:" + server.getAddress().getPort() + "/inference");
      fixture.config("RestClients.auraInferenceEndpoint.Features", List.of(JsonFeature.class.getName()));

      var run = client.start().process(BpmProcess.name("TestAuraInference").elementName("structuredOutput"))
          .execute();
      AuraInferenceData data = run.data().last();
      assertThat(data.getPerson().getFirstName()).isEqualTo("Ada");
      assertThat(data.getPerson().getLastName()).isEqualTo("Lovelace");

      var format = request.get().path("response_format");
      assertThat(format.path("type").asString()).isEqualTo("json_schema");
      var schema = format.path("json_schema");
      assertThat(schema.path("name").asString()).isEqualTo("Person");
      assertThat(schema.at("/schema/type").asString()).isEqualTo("object");
      assertThat(schema.at("/schema/properties/firstName/type").asString()).isEqualTo("string");
      assertThat(schema.at("/schema/properties/lastName/type").asString()).isEqualTo("string");
    } finally {
      server.stop(0);
    }
  }
}
