package com.axonivy.utils.smart.workflow.model.openai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;
import com.axonivy.utils.smart.workflow.model.utils.KnownOpenAiModel;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;
import dev.langchain4j.model.chat.request.DefaultChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiChatModel.OpenAiChatModelBuilder;

@IvyTest
public class TestOpenAiModelConfig {

  @Test
  void defaultsModel_fromIvyVariable(AppFixture fixture) {
    String legacy35 = "gpt-3.5-turbo";
    fixture.var(OpenAiConf.DEFAULT_MODEL, legacy35);
    var builder = OpenAiServiceConnector.buildOpenAiModel(buildModelOptions(legacy35, null));
    assertModel(builder, legacy35);
  }

  @Test
  void defaultsModel(AppFixture fixture) {
    fixture.var(OpenAiConf.DEFAULT_MODEL, "");
    var builder = OpenAiServiceConnector.buildOpenAiModel();
    assertModel(builder, "gpt-4.1-mini");
  }

  @Test
  void temperature_gpt4(AppFixture fixture) {
    var builder = OpenAiServiceConnector.buildOpenAiModel(buildModelOptions("gpt-4.1-mini", null));
    assertThat(builder).extracting("defaultRequestParameters")
        .extracting(r -> ((DefaultChatRequestParameters) r).temperature())
        .isEqualTo(0.0);
  }

  static Stream<String> reasoningModels() {
    return Stream.of(KnownOpenAiModel.values())
        .map(KnownOpenAiModel::modelName)
        .filter(KnownOpenAiModel::reasons);
  }

  @ParameterizedTest
  @MethodSource("reasoningModels")
  void temperature_reasoningModel(String model) {
    var builder = OpenAiServiceConnector.buildOpenAiModel(buildModelOptions(model, 0.5));
    assertThat(builder).extracting("defaultRequestParameters")
        .extracting(r -> ((DefaultChatRequestParameters) r).temperature())
        .isNull();
  }

  @Test
  void temperature_custom(AppFixture fixture) {
    var builder = OpenAiServiceConnector.buildOpenAiModel(buildModelOptions("gpt-4.1-mini", 0.5));
    assertThat(builder).extracting("defaultRequestParameters")
        .extracting(r -> ((DefaultChatRequestParameters) r).temperature())
        .isEqualTo(0.5);
  }

  private static void assertModel(OpenAiChatModelBuilder builder, String expect) {
    assertThat(builder).extracting("defaultRequestParameters")
      .extracting(r -> ((DefaultChatRequestParameters)r).modelName())
      .isEqualTo(expect);
  }

  private static ModelOptions buildModelOptions(String modelName, Double temperature) {
    return ModelOptions.builder()
        .modelName(modelName)
        .temperature(temperature)
        .build();
  }
}
