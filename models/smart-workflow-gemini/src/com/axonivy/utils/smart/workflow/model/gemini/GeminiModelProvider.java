package com.axonivy.utils.smart.workflow.model.gemini;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.axonivy.utils.smart.workflow.model.gemini.internal.GeminiReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.gemini.internal.GeminiServiceConnector;
import com.axonivy.utils.smart.workflow.model.gemini.internal.GeminiServiceConnector.GeminiConf;
import com.axonivy.utils.smart.workflow.model.gemini.internal.enums.GoogleAiGeminiChatModelName;
import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.model.chat.ChatModel;

public class GeminiModelProvider implements ChatModelProvider {

  public static String NAME = "Gemini";

  public interface InvocationParams {
    String THINKING_BUDGET = "thinkingBudget";
  }

  @Override
  public String name() {
    return NAME;
  }

  @Override
  public ChatModel setup(ModelOptions options) {
    var builder = GeminiServiceConnector.buildGeminiModel(options);
    if (options.structuredOutput()) {
      // Gemini currently does NOT support structured JSON responses.
      // Reference:
      // https://discuss.ai.google.dev/t/function-calling-with-a-response-mime-type-application-json-is-unsupported/105093
      Ivy.log().error("Structured output is unsupported.");
    }
    builder.listeners(options.listeners());
    return builder.build();
  }

  @Override
  public Map<String, Object> invocationParameters(ChatModel model, ModelOptions options) {
    var modelName = model.defaultRequestParameters().modelName();
    return GeminiReasoningEffortResolver.budget(modelName, options.reasoningEffort())
        .<Map<String, Object>>map(tokens -> Map.of(InvocationParams.THINKING_BUDGET, tokens))
        .orElse(Map.of());
  }

  @Override
  public List<String> models() {
    return Stream.of(GoogleAiGeminiChatModelName.values())
        .map(GoogleAiGeminiChatModelName::toString)
        .toList();
  }

  @Override
  public List<String> secretsVars() {
    return List.of(GeminiConf.API_KEY);
  }

}
