package com.axonivy.utils.smart.workflow.model.openai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.ai.OpenAIProvidersData;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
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

@IvyProcessTest
@EnabledIf("providerSelected")
class OpenAiModelE2E {

  private static final BpmProcess AGENT_TOOLS = BpmProcess.name("TestToolUser");
  private static final BpmProcess OPENAI_PROVIDERS = BpmProcess.name("OpenAIProviders");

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

  static Stream<Arguments> reasoningEffort_isAccepted() {
    return Stream.of("gpt-5.2", "gpt-5.4", "gpt-5.5", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna",
        "gpt-6-sol", "gpt-6-luna", "gpt-6.1-terra", "gpt-6-astra", "gpt-6.1-sol", "gpt-6.2-sol", "gpt-6.2-astra",
        "gpt-6.3-astra")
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
  @ValueSource(strings = {"gpt-6.2-sol", "gpt-6-luna", "gpt-6.3-astra"})
  void tools_e2e(String model, BpmClient client, AppFixture fixture) {
    fixture.var(OpenAiConf.DEFAULT_MODEL, model);
    var res = client.start().process(AGENT_TOOLS.elementName("math")).execute();
    TestToolUserData data = res.data().last();
    assertThat(data.getSum())
        .as("the Responses API accepts tools while the model reasons")
        .isEqualTo(2025);
  }

  @Test
  void documentReview_e2e(BpmClient client) {
    var res = client.start().process(OPENAI_PROVIDERS.elementName("startDocumentReview")).as().systemUser().execute();
    while (res.workflow().anyActiveTask().isPresent()) {
      res = client.start().anyActiveTask(res).as().systemUser().execute();
    }
    OpenAIProvidersData data = res.data().last();
    assertThat(List.of(data.getFacts(), data.getRootCauses(), data.getRisks(), data.getProposal(),
        data.getReview(), data.getActionPlan()))
        .allSatisfy(result -> assertThat(result).isNotBlank());

    assertThat(request("gpt-5.4-mini"))
        .as("unknown to Smart Workflow, so NONE is sent as LOW and without temperature")
        .contains("\"effort\":\"low\"")
        .doesNotContain("\"temperature\"");
    assertThat(request("gpt-6-luna"))
        .as("no temperature while the model reasons")
        .contains("\"effort\":\"medium\"")
        .doesNotContain("\"temperature\"");
    assertThat(request("gpt-6.1-terra"))
        .contains("\"effort\":\"none\"", "\"temperature\":0.8");
    assertThat(request("gpt-5.5"))
        .contains("\"effort\":\"none\"", "\"temperature\":0.2", "\"max_output_tokens\":800");
  }

  private String request(String model) {
    return log.infos().stream()
        .map(line -> line.replaceAll("\\s", ""))
        .filter(line -> line.startsWith("HTTPrequest") && line.contains("\"model\":\"" + model + "\""))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No request to " + model));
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
