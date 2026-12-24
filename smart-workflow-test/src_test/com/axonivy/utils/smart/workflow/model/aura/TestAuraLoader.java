package com.axonivy.utils.smart.workflow.model.aura;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.model.ChatModelFactory;
import com.axonivy.utils.smart.workflow.model.aura.internal.DocuWareServiceConnector.DocuWareConf;
import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.openai.OpenAiChatModel;

@IvyTest
class TestAuraLoader {

  private ChatModelProvider provider;

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(DocuWareConf.ORG_ID, "test-org");
    fixture.var(DocuWareConf.HOST, "aura.example.invalid");
    fixture.var(DocuWareConf.APP_ID, "test-app");
    provider = ChatModelFactory.create(DocuWareModelProvider.NAME).orElseThrow();
  }

  @Test
  void loadWithoutConfiguration(AppFixture fixture) {
    fixture.var(DocuWareConf.ORG_ID, "");
    assertThat(ChatModelFactory.create("DocuWare")).isPresent();
    assertThat(provider.models()).containsExactly("Aura");
  }

  @Test
  void usesOpenAiChatModel() {
    assertThat(provider.setup(ModelOptions.builder().build())).isInstanceOf(OpenAiChatModel.class);
  }

  @Test
  void usesAuraWhenModelIsOmittedOrExplicit() {
    assertThat(provider.setup(ModelOptions.builder().build()).defaultRequestParameters().modelName())
        .isEqualTo("Aura");
    assertThat(provider.setup(ModelOptions.builder().modelName("Aura").build()).defaultRequestParameters().modelName())
        .isEqualTo("Aura");
  }

  @Test
  void unknownModelIsRejected() {
    assertThatThrownBy(() -> provider.setup(ModelOptions.builder().modelName("some-model").build()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("supports only the Aura model");
  }

  @Test
  void customParameters() {
    var model = provider.setup(ModelOptions.builder().temperature(0.7).maxOutputTokens(512).build());
    assertThat(model.defaultRequestParameters().temperature()).isEqualTo(0.7);
    assertThat(model.defaultRequestParameters().maxOutputTokens()).isEqualTo(512);
  }

  @Test
  void advertisesJsonSchemaForStructuredOutput() {
    var model = provider.setup(ModelOptions.builder().structuredOutput(true).build());
    assertThat(model.supportedCapabilities()).containsExactly(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
  }

  @Test
  void usesPromptBasedStructuredOutputWithTools() {
    var model = provider.setup(ModelOptions.builder().structuredOutput(true).hasTools(true).build());
    assertThat(model.supportedCapabilities()).doesNotContain(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
  }

  @Test
  void secretsVarsIsEmpty() {
    assertThat(provider.secretsVars()).isEmpty();
    assertThat(provider.supportsEmbedding()).isFalse();
  }

  @Test
  void missingOrgId(AppFixture fixture) {
    fixture.var(DocuWareConf.ORG_ID, "");
    assertThatThrownBy(() -> provider.setup(ModelOptions.builder().build()))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(DocuWareConf.ORG_ID);
  }

  @Test
  void missingHost(AppFixture fixture) {
    fixture.var(DocuWareConf.HOST, "");
    assertThatThrownBy(() -> provider.setup(ModelOptions.builder().build()))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(DocuWareConf.HOST);
  }

  @Test
  void missingAppId(AppFixture fixture) {
    fixture.var(DocuWareConf.APP_ID, "");
    assertThatThrownBy(() -> provider.setup(ModelOptions.builder().build()))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(DocuWareConf.APP_ID);
  }
}
