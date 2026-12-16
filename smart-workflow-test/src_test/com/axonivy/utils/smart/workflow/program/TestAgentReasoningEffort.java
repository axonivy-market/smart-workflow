package com.axonivy.utils.smart.workflow.program;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmElement;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.test.RestResourceTest;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;

@RestResourceTest
class TestAgentReasoningEffort {

  private static final BpmElement REASONING_EFFORT = BpmProcess.name("TestToolUser").elementName("reasoningEffort");
  private static final BpmElement NOT_SET = BpmProcess.name("TestToolUser").elementName("expandQuery");

  private JsonNode request;

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(OpenAiConf.BASE_URL, OpenAiTestClient.localMockApiUrl("reasoningEffort"));
    fixture.var(OpenAiConf.API_KEY, "");
    fixture.var(OpenAiConf.DEFAULT_MODEL, "gpt-5.1");
    MockOpenAI.defineChat(chat -> {
      request = chat;
      return Response.ok(MockOpenAI.json("""
        { "status": "completed", "output": [ { "type": "message", "role": "assistant",
          "content": [ { "type": "output_text", "text": "done" } ] } ] }
        """)).build();
    });
  }

  @Test
  void reasoningEffort_isSentToModel(BpmClient client) {
    client.start().process(REASONING_EFFORT).execute();
    assertThat(request.get("reasoning").get("effort").asString()).isEqualTo("low");
    assertThat(request.get("include").toString())
        .as("the reasoning is passed back encrypted, as OpenAI stores nothing")
        .isEqualTo("[\"reasoning.encrypted_content\"]");
    assertThat(request.has("temperature"))
        .as("models do not support a temperature while they reason")
        .isFalse();
  }

  @Test
  void notSet_sendsNone(BpmClient client) {
    client.start().process(NOT_SET).execute();
    assertThat(request.has("reasoning")).isFalse();
  }

  @Test
  void noReasoningModel_sendsTemperature(BpmClient client, AppFixture fixture) {
    fixture.var(OpenAiConf.DEFAULT_MODEL, "gpt-4.1-mini");
    client.start().process(NOT_SET).execute();
    assertThat(request.has("reasoning")).isFalse();
    assertThat(request.has("include"))
        .as("models without reasoning reject encrypted reasoning")
        .isFalse();
    assertThat(request.get("temperature").asDouble()).isEqualTo(0.0);
  }
}
