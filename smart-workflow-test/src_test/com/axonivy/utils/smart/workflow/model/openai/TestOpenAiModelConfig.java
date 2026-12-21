package com.axonivy.utils.smart.workflow.model.openai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiResponsesChatModel;

@IvyTest
public class TestOpenAiModelConfig {

  @Test
  void defaultsModel_fromIvyVariable(AppFixture fixture) {
    String legacy35 = "gpt-3.5-turbo";
    fixture.var(OpenAiConf.DEFAULT_MODEL, legacy35);
    var builder = OpenAiServiceConnector.buildOpenAiModel(buildModelOptions(legacy35, null));
    assertThat(request(builder).modelName()).isEqualTo(legacy35);
  }

  @Test
  void defaultsModel(AppFixture fixture) {
    fixture.var(OpenAiConf.DEFAULT_MODEL, "");
    var builder = OpenAiServiceConnector.buildOpenAiModel();
    assertThat(request(builder).modelName()).isEqualTo("gpt-4.1-mini");
  }

  @Test
  void temperature_gpt4(AppFixture fixture) {
    var builder = OpenAiServiceConnector.buildOpenAiModel(buildModelOptions("gpt-4.1-mini", null));
    assertThat(request(builder).temperature()).isEqualTo(0.0);
  }

  @Test
  void temperature_reasoningModel(AppFixture fixture) {
    var builder = OpenAiServiceConnector.buildOpenAiModel(buildModelOptions("gpt-5.1", 0.5));
    assertThat(request(builder).temperature())
        .as("reasoning models do not take a temperature while they reason")
        .isNull();
  }

  @Test
  void temperature_custom(AppFixture fixture) {
    var builder = OpenAiServiceConnector.buildOpenAiModel(buildModelOptions("gpt-4.1-mini", 0.5));
    assertThat(request(builder).temperature()).isEqualTo(0.5);
  }

  private static ChatRequestParameters request(OpenAiResponsesChatModel.Builder builder) {
    return builder.build().defaultRequestParameters();
  }

  private static ModelOptions buildModelOptions(String modelName, Double temperature) {
    return ModelOptions.builder()
        .modelName(modelName)
        .temperature(temperature)
        .build();
  }
}
