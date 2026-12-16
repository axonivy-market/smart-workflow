package com.axonivy.utils.smart.workflow.model.openai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;
import com.axonivy.utils.smart.workflow.test.TestToolUserData;
import com.axonivy.utils.smart.workflow.test.utils.TestUtils;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.test.log.LoggerAccess;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.http.client.log.LoggingHttpClient;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModelName;

@IvyProcessTest
@EnabledIf("providerSelected")
class OpenAiModelE2E {

  private static final BpmProcess AGENT_TOOLS = BpmProcess.name("TestToolUser");

  @RegisterExtension
  LoggerAccess log = new LoggerAccess(LoggingHttpClient.class.getName());

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(AiConf.DEFAULT_PROVIDER, OpenAiModelProvider.NAME); // enforce OpenAI!
    fixture.var(OpenAiConf.API_KEY, TestUtils.getSystemProperty("OPEN_AI_API_KEY"));
  }

  @Test
  void structuredOutput_e2e(BpmClient client) {
    Ivy.session().loginSessionUser("James", "secret");
    var res = client.start()
        .process(AGENT_TOOLS.elementName("structuredOutput"))
        .as().session(Ivy.session())
        .execute();
    TestToolUserData data = res.data().last();
    assertThat(data.getPerson().getFirstName())
        .isEqualTo("James");
  }

  @Test
  void reasoningEffort_e2e(BpmClient client, AppFixture fixture) {
    fixture.var(OpenAiConf.DEFAULT_MODEL, "gpt-5.1");
    var res = client.start().process(AGENT_TOOLS.elementName("reasoningEffort")).execute();
    TestToolUserData data = res.data().last();
    assertThat(data.getResult()).isNotBlank();
    assertThat(log.infos()).anyMatch(line -> line.contains("/responses") && line.contains("\"effort\""));
  }

  static Stream<Arguments> reasoningEffort_isAccepted() {
    var resolver = new OpenAiReasoningEffortResolver();
    return Stream.of(OpenAiChatModelName.values())
        .map(OpenAiChatModelName::toString)
        .filter(model -> !model.matches(".*-\\d{4}-\\d{2}-\\d{2}"))
        .filter(resolver::isKnownReasoningModel)
        .flatMap(model -> Stream.of(ReasoningEffort.values()).map(effort -> Arguments.of(model, effort)));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource
  void reasoningEffort_isAccepted(String model, ReasoningEffort effort) {
    var answer = chat(new OpenAiModelProvider().setup(ModelOptions.builder()
        .modelName(model)
        .reasoningEffort(effort)
        .build()));
    assertThat(answer).isNotBlank();
  }

  @ParameterizedTest
  @EnumSource(ReasoningEffort.class)
  void reasoningEffort_isAccepted_unknownModel(ReasoningEffort effort) {
    var answer = chat(new OpenAiModelProvider().setup(ModelOptions.builder()
        .modelName("gpt-6-astra")
        .reasoningEffort(effort)
        .build()));
    assertThat(answer).isNotBlank();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-4.1-mini", "gpt-6-luna", "gpt-6.3-astra"})
  void tools_e2e(String model, BpmClient client, AppFixture fixture) {
    fixture.var(OpenAiConf.DEFAULT_MODEL, model);
    var res = client.start().process(AGENT_TOOLS.elementName("math")).execute();
    TestToolUserData data = res.data().last();
    assertThat(data.getSum())
        .as("the Responses API accepts tools while the model reasons")
        .isEqualTo(2025);
  }

  private static String chat(ChatModel model) {
    try {
      return model.chat("Reply with OK");
    } catch (ModelNotFoundException ex) {
      return Assumptions.abort("The model is not available for this API key: " + ex.getMessage());
    }
  }

  static boolean providerSelected() {
    return TestUtils.isProviderEnabled(OpenAiModelProvider.NAME);
  }

}
