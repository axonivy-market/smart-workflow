package com.axonivy.utils.smart.workflow.model.aura.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.ai.mock.MockAura;
import com.axonivy.utils.aura.AuraInferenceData;
import com.axonivy.utils.smart.workflow.model.aura.internal.AuraServiceConnector.DocuWareConf;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.rest.client.mapper.JsonFeature;
import ch.ivyteam.test.RestResourceTest;
import ch.ivyteam.test.resource.ResourceResponder;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;

@RestResourceTest
class TestAuraServiceConnector {

  @Test
  void postsAuraInferenceRequestAndReturnsTopLevelContent(ResourceResponder responder) {
    MockAura.defineInference(request -> {
      assertThat(request.get("messages").get(0).get("role").asString()).isEqualTo("user");
      assertThat(request.get("messages").get(0).get("content").asString()).isEqualTo("Tell me who I am");
      assertThat(request.has("model")).isFalse();
      assertThat(request.has("response_format")).isFalse();
      assertThat(request.get("stream").asBoolean()).isFalse();
      assertThat(request.get("use_history").asBoolean()).isFalse();
      assertThat(request.get("temperature").asDouble()).isEqualTo(0.0);
      return responder.send("text-response.json");
    });

    var target = Ivy.rest().client("auraMockClient")
        .register(MockAura.ClientHeaders.class)
        .path("api/v1/test-org/inference");
    var model = AuraServiceConnector.buildAuraModel(ModelOptions.builder().build(), target);

    var response = model.chat(ChatRequest.builder().messages(UserMessage.from("Tell me who I am")).build());

    assertThat(response.aiMessage().text()).isEqualTo("You are James");
  }

  @Test
  void mapsAuraStructuredOutputToTypedProcessData(AppFixture fixture, BpmClient client, ResourceResponder responder) {
    fixture.var(DocuWareConf.ORG_ID, "test-org");
    fixture.var(DocuWareConf.HOST, "aura.example.invalid");
    fixture.var(DocuWareConf.APP_ID, "test-app");
    fixture.config("RestClients.auraInferenceEndpoint.Url",
        "{ivy.app.baseurl}/api/" + MockAura.PATH_SUFFIX + "/api/v1/test-org/inference");
    fixture.config("RestClients.auraInferenceEndpoint.Features",
        List.of(JsonFeature.class.getName(), MockAura.ClientHeaders.class.getName()));
    MockAura.defineInference(request -> {
      var format = request.path("response_format");
      assertThat(format.path("type").asString()).isEqualTo("json_schema");
      var schema = format.path("json_schema");
      assertThat(schema.path("name").asString()).isEqualTo("Person");
      assertThat(schema.at("/schema/type").asString()).isEqualTo("object");
      assertThat(schema.at("/schema/properties/firstName/type").asString()).isEqualTo("string");
      assertThat(schema.at("/schema/properties/lastName/type").asString()).isEqualTo("string");
      return responder.send("person-response.json");
    });

    AuraInferenceData data = client.start().process(BpmProcess.name("TestAuraInference").elementName("structuredOutput"))
        .execute().data().last();

    assertThat(data.getPerson().getFirstName()).isEqualTo("Ada");
    assertThat(data.getPerson().getLastName()).isEqualTo("Lovelace");
  }
}
