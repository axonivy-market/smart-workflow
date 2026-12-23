package com.axonivy.utils.smart.workflow.hibernate;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.human.HumanDecision;
import com.axonivy.utils.smart.workflow.memory.store.BusinessDataMemory;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;

import Patterns.HumanInTheLoop.HibernationData;
import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.ExecutionResult;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.workflow.ITask;
import ch.ivyteam.test.RestResourceTest;
import ch.ivyteam.test.resource.ResourceResponder;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageType;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

@RestResourceTest
public class TestHumanInTheLoop {

  private static final BpmProcess HIBERNATION_PLAYGROUND = BpmProcess.name("Hibernation");
  private static final String ENCRYPTED = "gAAAAB-encrypted-reasoning";
  private final ResourceResponder responder = new ResourceResponder(getClass());

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(OpenAiConf.BASE_URL, OpenAiTestClient.localMockApiUrl("tool-demo"));
    fixture.var(OpenAiConf.API_KEY, "");
  }

  @Test
  void askUserOptions_escalation(BpmClient client) {
    MockOpenAI.defineChat(this::humanInTheLoopChat);
    var result = askIceCream(client);

    ITask initTask = result.workflow().activeTasks().getLast();
    assertThat(initTask.getName())
        .as("Workflow task involves human in the ongoing AI conversion")
        .isEqualTo("Assisted: Which ice cream would you like to eat today?");

    HibernationData initData = result.data().last();
    var memoryMessages = new BusinessDataMemory().getMessages(initData.getAiMemoryId());
    assertThat(memoryMessages)
        .extracting(ChatMessage::type)
        .as("Agent memory is persistent; to survive engine reboots and long running tasks.")
        .containsExactly(ChatMessageType.SYSTEM, ChatMessageType.USER, ChatMessageType.AI);

    var finished = client.start()
        .anyActiveTask(result)
        .as().everybody()
        .execute();
    HibernationData finalData = finished.data().last();
    assertThat(finalData.getIceCream())
        .contains("Chocolate");
    assertThat(new BusinessDataMemory().getMessages(initData.getAiMemoryId()))
        .as("Memory should be evicted after human resolution")
        .isEmpty();
    assertThat(finalData.getAiMemoryId())
        .as("Memory id should be evicted after human resolution")
        .isEmpty();
  }

  @Test
  void reasoningModel_resumesWithEncryptedReasoning(BpmClient client, AppFixture fixture) {
    fixture.var(OpenAiConf.DEFAULT_MODEL, "gpt-5.1");
    var requests = new ArrayList<JsonNode>();
    MockOpenAI.defineChat(request -> {
      requests.add(request);
      return requests.size() == 1
          ? withReasoning("humanTool-r1.json")
          : responder.send("humanTool-r2.json");
    });
    var result = askIceCream(client);
    client.start().anyActiveTask(result).as().everybody().execute();

    var input = requests.getLast().get("input");
    assertThat(input.valueStream().map(item -> item.get("type").asString()))
        .as("the reasoning saved in the memory goes back with the answer of the human")
        .containsExactly("message", "message", "reasoning", "function_call", "function_call_output", "message");
    assertThat(input.get(2).get("encrypted_content").asString()).isEqualTo(ENCRYPTED);
  }

  private ExecutionResult askIceCream(BpmClient client) {
    client.mock()
        .uiOf(HIBERNATION_PLAYGROUND.elementName("UserFeedback"))
        .with((params, results) -> {
          var decision = (HumanDecision) params.get("decision");
          assertThat(decision.getQuestion())
              .isEqualTo("Which ice cream would you like to eat today?");
          results.set("first", decision.getOptions().getFirst());
        });
    return client.start()
        .process(HIBERNATION_PLAYGROUND.elementName("joinedForces"))
        .execute();
  }

  private Response withReasoning(String recording) {
    var answer = MockOpenAI.json(responder.load(recording));
    ((ArrayNode) answer.get("output")).insertObject(0)
        .put("type", "reasoning")
        .put("id", "rs_1")
        .put("encrypted_content", ENCRYPTED)
        .putArray("summary");
    return Response.ok(answer.toString()).build();
  }

  private Response humanInTheLoopChat(JsonNode req) {
    System.out.println(req.toPrettyString());
    JsonNode input = req.get("input");
    if (input.size() == 2) {
      return responder.send("humanTool-r1.json");
    }
    var humanToolResult = input.get(3);
    assertThat(humanToolResult.get("type").asString())
        .isEqualTo("function_call_output");
    assertThat(humanToolResult.get("output").asString())
        .isEqualTo("Chocolate");
    return responder.send("humanTool-r2.json");
  }

}
