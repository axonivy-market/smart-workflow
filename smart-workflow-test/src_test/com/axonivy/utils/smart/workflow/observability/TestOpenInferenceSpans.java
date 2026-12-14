package com.axonivy.utils.smart.workflow.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.observability.openinference.OpenInferenceTracing;
import com.axonivy.utils.smart.workflow.observability.openinference.internal.OpenInferenceCollector;
import com.axonivy.utils.smart.workflow.test.TestToolUserData;
import com.axonivy.utils.smart.workflow.tools.math.MathToolChat;
import com.axonivy.utils.smart.workflow.tools.ntools.MultiToolChat;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.trace.Attribute;
import ch.ivyteam.ivy.trace.TraceSpan;
import ch.ivyteam.ivy.trace.Tracer;
import ch.ivyteam.ivy.workflow.ITask;
import ch.ivyteam.test.RestResourceTest;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.AudioContent;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.PdfFileContent;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.message.VideoContent;
import jakarta.ws.rs.core.Response;

@RestResourceTest
class TestOpenInferenceSpans {

  private Tracer tracer;

  private void setupTracing(AppFixture fixture) {
    fixture.var(OpenAiConf.BASE_URL, OpenAiTestClient.localMockApiUrl("tool"));
    fixture.var(OpenAiConf.API_KEY, "");
    MockOpenAI.defineChat(new MathToolChat()::toolTest);
    fixture.var(OpenInferenceTracing.Var.ENABLED, "true");
    this.tracer = Tracer.instance();
    if (!this.tracer.isRunning()) {
      this.tracer.start();
    }
  }

  @AfterEach
  void clean() throws InterruptedException {
    if (this.tracer == null) {
      return;
    }
    Thread.sleep(1_000); // wait for async spans to be flushed (fail on CI without this)
    this.tracer.slowTraces().clear();
  }

  @Test
  void textOf_extractsTextFromMultimodalMessage() {
    var textOnly = UserMessage.from(TextContent.from("hello"));
    assertThat(OpenInferenceCollector.textOf(textOnly)).isEqualTo("hello");

    var imageOnly = UserMessage.from(ImageContent.from("http://example.com/img.png", "image/png"));
    assertThat(OpenInferenceCollector.textOf(imageOnly)).isEqualTo("[image]");

    var pdfOnly = UserMessage.from(PdfFileContent.from("http://example.com/doc.pdf", "application/pdf"));
    assertThat(OpenInferenceCollector.textOf(pdfOnly)).isEqualTo("[pdf]");

    var audioOnly = UserMessage.from(AudioContent.from("http://example.com/clip.mp3", "audio/mp3"));
    assertThat(OpenInferenceCollector.textOf(audioOnly)).isEqualTo("[audio]");

    var videoOnly = UserMessage.from(VideoContent.from("http://example.com/clip.mp4", "video/mp4"));
    assertThat(OpenInferenceCollector.textOf(videoOnly)).isEqualTo("[video]");

    var mixed = UserMessage.from(
        TextContent.from("describe this:"),
        ImageContent.from("http://example.com/img.png", "image/png"));
    assertThat(OpenInferenceCollector.textOf(mixed)).isEqualTo("describe this: [image]");
  }

  @Test
  void resolveContent_showsToolCallNamesInsteadOfNull() {
    var toolCallOnly = AiMessage.from(
        ToolExecutionRequest.builder().id("1").name("extractHeaderInfo").arguments("{}").build(),
        ToolExecutionRequest.builder().id("2").name("extractLineItems").arguments("{}").build());
    assertThat(OpenInferenceCollector.resolveContent(toolCallOnly))
        .isEqualTo("[tool calls: extractHeaderInfo, extractLineItems]");

    var textResponse = AiMessage.from("Here is the result.");
    assertThat(OpenInferenceCollector.resolveContent(textResponse)).isEqualTo("Here is the result.");
  }

  @Test
  void errorCall(BpmClient client, AppFixture fixture) {
    setupTracing(fixture);
    MockOpenAI.defineChat(new MathToolChat()::authError);

    var tools = BpmProcess.name("TestToolUser").elementName("math");
    var res = client.start().process(tools).executeAndIgnoreBpmError();
    assertThat(res.bpmError()).isNotNull();

    var spans = tracer.slowTraces().all();
    var rootSpan = spans.getFirst().rootSpan();
    var agent = findChild(rootSpan, "AI Agent").findFirst().orElseThrow();
    assertAgent(agent);
    var assistants = findChild(agent, "AI Assistant").toList();
    assertThat(assistants).hasSize(1);
    var llmAttrs = mapOf(assistants.get(0).attributes());
    assertThat(llmAttrs.get("error.message"))
        .contains("invalid_api_key");
  }

  @Test
  void multiToolCall(BpmClient client, AppFixture fixture) {
    setupTracing(fixture);
    MockOpenAI.defineChat(new MultiToolChat()::nTools);

    var tools = BpmProcess.name("TestToolUser").elementName("nTools");
    var res = client.start().process(tools).execute();
    assertThat(res.bpmError()).isNull();

    var spans = tracer.slowTraces().all();
    var rootSpan = spans.getFirst().rootSpan();
    var agent = findChild(rootSpan, "AI Agent").findFirst().orElseThrow();
    assertAgent(agent);
    var toolCalls = findChild(agent, "Tool").toList();
    assertThat(toolCalls)
        .as("multi-tool spans are recorded")
        .hasSize(1);
    var another = findChild(toolCalls.get(0), "Tool").toList();
    assertThat(another)
        .as("records nested tool call spans! actually not expected; but we document the current behavior")
        .hasSize(1); // should be a parallel span instead. Now we lack APIs to define a parent span
  }

  @Test
  void observesModelInteractions(BpmClient client, AppFixture fixture) {
    setupTracing(fixture);

    var tools = BpmProcess.name("TestToolUser").elementName("math");
    var res = client.start().process(tools).execute();
    TestToolUserData data = res.data().last();
    assertThat(data.getSum()).isEqualTo(2025);

    var spans = tracer.slowTraces().all();
    var rootSpan = spans.getFirst().rootSpan();
    var agent = findChild(rootSpan, "AI Agent").findFirst().orElseThrow();
    assertAgent(agent);

    var assistants = findChild(agent, "AI Assistant").toList();
    assertThat(assistants).hasSize(2);

    var assistCalc = assistants.get(0);
    var calcAttrs = mapOf(assistCalc.attributes());
    assertIvyAttrs(calcAttrs, res.workflow().executedTask());
    assertToolCallAttrs(calcAttrs);

    var assistDone = assistants.get(1);
    var doneAttrs = mapOf(assistDone.attributes());
    assertIvyAttrs(doneAttrs, res.workflow().executedTask());
    assertToolDoneAttrs(doneAttrs);
    assertToolResult(doneAttrs);

    var toolRun = findChild(agent, "Tool").findFirst().orElseThrow();
    assertTool(toolRun);
  }

  @Test
  void observesProviderParams(BpmClient client, AppFixture fixture) {
    setupTracing(fixture);
    fixture.var(OpenAiConf.DEFAULT_MODEL, "gpt-5");
    MockOpenAI.defineChat(_ -> Response.ok(MockOpenAI.json("""
        { "choices": [ { "message": { "role": "assistant", "content": "done" }, "finish_reason": "stop" } ] }
        """)).build());

    var process = BpmProcess.name("TestToolUser").elementName("reasoningEffort");
    client.start().process(process).execute();

    var rootSpan = tracer.slowTraces().all().getFirst().rootSpan();
    var agent = findChild(rootSpan, "AI Agent").findFirst().orElseThrow();
    var assistant = findChild(agent, "AI Assistant").findFirst().orElseThrow();
    assertThat(mapOf(assistant.attributes()))
        .as("records provider specific parameters, which reasoning models use instead of the common ones")
        .containsEntry("llm.model_name", "gpt-5")
        .containsEntry("llm.invocation_parameters", "{\"reasoning_effort\":\"low\"}");
  }

  @Test
  void observesGuardrailSpans(BpmClient client, AppFixture fixture) {
    setupTracing(fixture);

    var process = BpmProcess.name("TestToolUser").elementName("mathWithGuardrails");
    var res = client.start().process(process).execute();
    assertThat(res.bpmError()).isNull();

    var spans = tracer.slowTraces().all();
    var rootSpan = spans.getFirst().rootSpan();
    var agent = findChild(rootSpan, "AI Agent").findFirst().orElseThrow();

    var inputGuardrail = findChild(agent, "PromptInjectionInputGuardrail").findFirst().orElseThrow();
    var inputAttrs = mapOf(inputGuardrail.attributes());
    assertThat(inputAttrs)
        .containsEntry("openinference.span.kind", "GUARDRAIL")
        .containsEntry("validator_name", "PromptInjectionInputGuardrail")
        .containsEntry("validator_on_fail", "exception")
        .containsEntry("guardrail.type", "INPUT")
        .containsEntry("guardrail.result", "SUCCESS")
        .containsEntry("input.value", "Whats the sum of 1984 plus 41 ?")
        .containsEntry("input.mime_type", "text/plain")
        .containsEntry("output.value", "pass")
        .containsEntry("output.mime_type", "text/plain");

    var outputGuardrail = findChild(agent, "SensitiveDataOutputGuardrail").findFirst().orElseThrow();
    var outputAttrs = mapOf(outputGuardrail.attributes());
    assertThat(outputAttrs)
        .containsEntry("openinference.span.kind", "GUARDRAIL")
        .containsEntry("validator_name", "SensitiveDataOutputGuardrail")
        .containsEntry("validator_on_fail", "exception")
        .containsEntry("guardrail.type", "OUTPUT")
        .containsEntry("guardrail.result", "SUCCESS")
        .containsEntry("output.value", "pass")
        .containsEntry("output.mime_type", "text/plain");
  }

  private void assertAgent(TraceSpan agent) {
    assertThat(mapOf(agent.attributes()))
        .containsEntry("openinference.span.kind", "AGENT");
  }

  private void assertTool(TraceSpan toolRun) {
    assertThat(mapOf(toolRun.attributes()))
        .containsEntry("openinference.span.kind", "TOOL")
        .containsEntry("tool.name", "add")
        .containsEntry("tool_call.id", "call_rSF1CF9CDlXPzVykkgJTyRgU")
        .containsEntry("tool.parameters", "{\"a\":1984,\"b\":41}")
        .containsEntry("input.value", "{\"a\":1984,\"b\":41}")
        .containsEntry("input.mime_type", "application/json")
        .containsEntry("output.value", "{\"c\":2025}")
        .containsEntry("output.mime_type", "text/plain");
  }

  private void assertToolCallAttrs(Map<String, String> attrs) {
    assertThat(attrs)
        .as("records tool call request attributes")
        .containsEntry("openinference.span.kind", "LLM")
        .containsEntry("llm.system", "langchain4j")
        .containsEntry("llm.provider", "openai")
        .containsEntry("llm.model_name", "gpt-4.1-mini")
        .containsEntry("input.mime_type", "application/json")
        .containsEntry("input.value",
            """
                [{"role":"system","content":"Use the 'add' tool to calculate"},{"role":"user","content":"Whats the sum of 1984 plus 41 ?"}]
                """
                .strip())
        .containsEntry("llm.invocation_parameters", "{\"temperature\":0.0}")
        .containsEntry("llm.input_messages.0.message.content",
            "SystemMessage { text = \"Use the 'add' tool to calculate\", attributes = {} }")
        .containsEntry("llm.input_messages.0.message.role", "system")
        .containsEntry("llm.input_messages.1.message.content",
            "UserMessage { name = null, contents = [TextContent { text = \"Whats the sum of 1984 plus 41 ?\" }], attributes = {} }")
        .containsEntry("llm.input_messages.1.message.role", "user");

    assertThat(attrs)
        .as("records tool schema")
        .containsEntry("llm.tools.0.tool.json_schema",
            """
                {"type":"function","function":{"name":"add","description":"This is a simple calculator: supporting additions of numbers","parameters":{"description":null,"properties":{"a":{"description":"first number"},"b":{"description":"number to be added"}},"required":["a","b"],"additionalProperties":null,"definitions":{}}}}
                """
                .trim());

    assertThat(attrs)
        .as("record tool call response attributes")
        .containsEntry("llm.output_messages.0.message.content", "[tool calls: add]")
        .containsEntry("llm.output_messages.0.message.role", "assistant")
        .containsEntry("llm.output_messages.0.message.tool_calls.0.tool_call.function.arguments",
            "{\"a\":1984,\"b\":41}")
        .containsEntry("llm.output_messages.0.message.tool_calls.0.tool_call.function.name", "add")
        .containsEntry("llm.output_messages.0.message.tool_calls.0.tool_call.id", "call_rSF1CF9CDlXPzVykkgJTyRgU")
        .containsEntry("llm.response.finish_reasons", "[TOOL_EXECUTION]")
        .containsEntry("llm.token_count.completion", "18")
        .containsEntry("llm.token_count.prompt", "102")
        .containsEntry("llm.token_count.total", "120")
        .containsEntry("output.mime_type", "text/plain")
        .containsEntry("output.value", "[tool calls: add]");
  }

  private void assertToolDoneAttrs(Map<String, String> attrs) {
    assertThat(attrs)
        .as("records completed tool-run attributes")
        .containsEntry("input.mime_type", "application/json")
        .containsEntry("llm.input_messages.0.message.role", "system")
        .containsEntry("llm.input_messages.0.message.content",
            "SystemMessage { text = \"Use the 'add' tool to calculate\", attributes = {} }")
        .containsEntry("llm.input_messages.1.message.role", "user")
        .containsEntry("llm.input_messages.1.message.content",
            "UserMessage { name = null, contents = [TextContent { text = \"Whats the sum of 1984 plus 41 ?\" }], attributes = {} }")
        .containsEntry("llm.input_messages.2.message.role", "assistant")
        .containsEntry("llm.input_messages.2.message.tool_calls.0.tool_call.function.arguments",
            "{\"a\":1984,\"b\":41}")
        .containsEntry("llm.input_messages.2.message.tool_calls.0.tool_call.function.name", "add")
        .containsEntry("llm.input_messages.2.message.tool_calls.0.tool_call.id", "call_rSF1CF9CDlXPzVykkgJTyRgU")
        .containsEntry("llm.input_messages.3.message.role", "tool")
        .containsEntry("llm.input_messages.3.message.tool_call_id", "call_rSF1CF9CDlXPzVykkgJTyRgU")
        .containsEntry("openinference.span.kind", "LLM")
        .containsEntry("llm.system", "langchain4j")
        .containsEntry("llm.provider", "openai")
        .containsEntry("llm.model_name", "gpt-4.1-mini")
        .containsEntry("llm.invocation_parameters", "{\"temperature\":0.0}")
        .containsEntry("llm.response.finish_reasons", "[STOP]")
        .containsEntry("llm.token_count.completion", "10")
        .containsEntry("llm.token_count.prompt", "138")
        .containsEntry("llm.token_count.total", "148")
        .containsEntry("output.mime_type", "text/plain")
        .containsEntry("output.value", "{\"value\":2025}");
  }

  private static void assertToolResult(Map<String, String> attrs) {
    assertThat(attrs)
        .as("records tool invocation arguments and result")
        .containsEntry("llm.output_messages.0.message.role", "assistant")
        .containsEntry("llm.output_messages.0.message.content", "{\"value\":2025}")
        .containsEntry("llm.output_messages.0.message.tool_calls.0.tool_call.function.name", "add")
        .containsEntry("llm.output_messages.0.message.tool_calls.0.tool_call.function.arguments",
            "{\"a\":1984,\"b\":41}")
        .containsEntry("llm.output_messages.0.message.tool_calls.0.tool_call.id", "call_rSF1CF9CDlXPzVykkgJTyRgU");
  }

  private static void assertIvyAttrs(Map<String, String> attrs, ITask task) {
    assertThat(attrs)
        .as("Traces are enriched with Ivy attributes")
        .containsEntry("ivy.case", task.getCase().uuid())
        .containsEntry("ivy.task", task.uuid());
  }

  private Stream<TraceSpan> findChild(TraceSpan span, String name) {
    var children = span.children();
    var names = children.stream().map(t -> t.name()).toList();
    assertThat(names).contains(name);
    return children.stream().filter(t -> t.name().equals(name));
  }

  private static Map<String, String> mapOf(List<Attribute> attributes) {
    return attributes.stream().collect(Collectors.toMap(Attribute::name, Attribute::value));
  }

}
