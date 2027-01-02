package com.axonivy.utils.smart.workflow.components.chatbot.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.components.chatbot.agent.ChatbotAgents;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.ChatbotChat;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.test.RestResourceTest;

@RestResourceTest
class TestSubProcessCaller {

  @BeforeEach
  void setup(AppFixture fixture) {
    ChatbotChat.useMockAi(fixture, "chatbot-adapter");
  }

  @Test
  void call_passesParamAndReturnsResults() {
    var ai = ChatbotChat.answering("Hello!");

    var result = SubProcessCaller.call(ChatbotAgents.ASK_SIGNATURE, Map.of("query", "Hi"));

    assertThat(ai.lastUserMessage()).isEqualTo("Hi");
    assertThat(result).containsEntry("answer", "Hello!");
  }

  @Test
  void call_asSessionUser_findsAndCallsSubProcess() throws Exception {
    ChatbotChat.answering("Hello!");
    Ivy.session().loginSessionUser("James", "secret");
    var session = Ivy.session();

    // the test thread runs as system; a dialog request does not
    var result = session.getSecurityContext().executeAs(
        () -> SubProcessCaller.call(ChatbotAgents.ASK_SIGNATURE, Map.of("query", "Hi")), session);

    assertThat(result).containsEntry("answer", "Hello!");
  }

  @Test
  void call_unknownSignature_fails() {
    assertThatThrownBy(() -> SubProcessCaller.call("unknownProcess(String)", Map.of("query", "Hi")))
        .hasMessageContaining("Expected one subprocess with signature 'unknownProcess(String)', found 0.");
  }
}
