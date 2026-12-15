package com.axonivy.utils.smart.workflow.model.openai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiReasoningEffortResolver;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.spi.ReasoningEffort;

import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.test.log.LoggerAccess;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;

@IvyTest
class TestOpenAiReasoningEffort {

  @RegisterExtension
  LoggerAccess log = new LoggerAccess();

  private final OpenAiReasoningEffortResolver resolver = new OpenAiReasoningEffortResolver();

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
      "gpt-5.1, LOW", "gpt-5.1, MEDIUM", "gpt-5.1, HIGH",
      "gpt-6-luna, LOW", "gpt-6-luna, MEDIUM", "gpt-6-luna, HIGH"})
  void sentAsIs(String model, ReasoningEffort effort) {
    assertThat(resolver.resolve(model, effort)).contains(effort.getText());
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-5.1", "gpt-5.2", "gpt-5.4", "gpt-5.5", "gpt-5.6-sol",
      "gpt-5.6-terra", "gpt-5.6-luna", "gpt-6-sol", "gpt-6-luna", "gpt-6.1-terra"})
  void none_sentAsIs(String model) {
    assertThat(resolver.resolve(model, ReasoningEffort.NONE)).contains("none");
    assertThat(log.warnings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-4o", "gpt-4o-mini", "gpt-4.1", "gpt-4.1-mini"})
  void noReasoning(String model) {
    for (var effort : ReasoningEffort.values()) {
      assertThat(resolver.resolve(model, effort)).as(effort.name()).isEmpty();
    }
    assertThat(log.warnings()).containsExactlyElementsOf(
        Stream.of(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH)
            .map(effort -> "Ignoring reasoning effort " + effort + ", because it is not supported for model '"
                + model + "'.")
            .toList());
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-3.5-turbo", "gpt-4", "gpt-5", "o3", "gpt-5.1-2025-11-13",
      "gpt-6-astra", "gpt-6.1-sol", "gpt-6.2-sol", "unknown"})
  void unknownModel(String model) {
    for (var effort : ReasoningEffort.values()) {
      assertThat(resolver.resolve(model, effort)).as(effort.name()).isEmpty();
    }
    assertThat(log.warnings()).containsExactlyElementsOf(Stream.of(ReasoningEffort.values())
        .map(effort -> "Model '" + model + "' is unknown, so reasoning effort " + effort + " is not sent.")
        .toList());
  }

  @Test
  void notSet() {
    assertThat(resolver.resolve("gpt-5.1", null)).isEmpty();
    assertThat(resolver.resolve("unknown", null)).isEmpty();
    assertThat(log.warnings()).isEmpty();
  }

  @Test
  void request_effort() {
    var request = request("gpt-5.1", ReasoningEffort.LOW);
    assertThat(request.reasoningEffort()).isEqualTo("low");
    assertThat(request.temperature()).isNull();
    assertThat(request.maxOutputTokens()).isNull();
    assertThat(request.maxCompletionTokens()).isEqualTo(512);
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-5.1", "gpt-6-luna"})
  void request_none(String model) {
    var request = request(model, ReasoningEffort.NONE);
    assertThat(request.reasoningEffort()).isEqualTo("none");
    assertThat(request.temperature()).isEqualTo(0.5);
    assertThat(request.maxOutputTokens()).isNull();
    assertThat(request.maxCompletionTokens()).isEqualTo(512);
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-5.1", "gpt-6-luna"})
  void request_notSet(String model) {
    var request = request(model, null);
    assertThat(request.reasoningEffort()).isNull();
    assertThat(request.temperature()).isNull();
    assertThat(request.maxOutputTokens()).isNull();
    assertThat(request.maxCompletionTokens()).isEqualTo(512);
  }

  @ParameterizedTest
  @EnumSource(ReasoningEffort.class)
  void request_unknownModel(ReasoningEffort effort) {
    var request = request("gpt-6-astra", effort);
    assertThat(request).isEqualTo(request("gpt-6-astra", null));
    assertThat(request.reasoningEffort()).isNull();
    assertThat(request.temperature()).isEqualTo(0.5);
    assertThat(request.maxOutputTokens()).isEqualTo(512);
  }

  private static OpenAiChatRequestParameters request(String model, ReasoningEffort effort) {
    return OpenAiServiceConnector.buildOpenAiModel(ModelOptions.builder()
        .modelName(model)
        .temperature(0.5)
        .maxOutputTokens(512)
        .reasoningEffort(effort)
        .build())
        .build()
        .defaultRequestParameters();
  }
}
