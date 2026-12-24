package com.axonivy.utils.smart.workflow.model.aura.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.glassfish.jersey.client.ClientProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.model.aura.internal.DocuWareServiceConnector.DocuWareConf;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.environment.IvyTest;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.Form;
import jakarta.ws.rs.core.Response;

@IvyTest
class TestAuraInferenceDestination {

  private static final String HOST = "tenant.example.invalid";
  private static final String ORG = "test-org";
  private static final String PATH = "/docuware/aura/api/v1/test-org/inference";

  @Test
  void acceptsConfiguredEndpoint() {
    AuraOAuth2Feature.requireInferenceDestination(URI.create("https://" + HOST + PATH), HOST, ORG);
  }

  @Test
  void configuredRestClientRejectsChangedPathBeforeOAuth(AppFixture fixture) {
    fixture.var(DocuWareConf.HOST, HOST);
    fixture.var(DocuWareConf.ORG_ID, ORG);
    fixture.var(DocuWareConf.APP_ID, "test-app");
    var target = Ivy.rest().client("auraInferenceEndpoint")
        .resolveTemplate("host", HOST)
        .resolveTemplate("orgId", ORG)
        .path("other");

    assertThatThrownBy(() -> target.request().post(Entity.json("{}")))
        .hasRootCauseMessage("Aura REST client URL does not match the configured inference endpoint.");
  }

  @Test
  void tokenPostUsesItsOwnDestinationWithoutBearerOrRedirects(AppFixture fixture) {
    fixture.var(DocuWareConf.HOST, HOST);
    fixture.var(DocuWareConf.ORG_ID, ORG);
    ClientRequestFilter observeTokenRequest = request -> {
      assertThat(request.getHeaders()).doesNotContainKey("Authorization");
      assertThat(request.getProperty(ClientProperties.FOLLOW_REDIRECTS)).isEqualTo(false);
      request.abortWith(Response.noContent().build());
    };
    try (var client = ClientBuilder.newClient()
        .property(AuraOAuth2Feature.Property.AUTH_BASE_URI, "https://login.docuware.cloud/" + ORG + "/connect")
        .register(AuraOAuth2Feature.class)
        .register(observeTokenRequest)) {
      var tokenTarget = client.target("https://login.docuware.cloud/" + ORG + "/connect/token");
      var form = new Form().param("code", "synthetic-code");
      try (var response = AuraOAuth2Feature.postToken(tokenTarget, form)) {
        assertThat(response.getStatus()).isEqualTo(204);
      }
      assertThatThrownBy(() -> tokenTarget.request().post(Entity.form(form)))
          .hasRootCauseMessage("Aura REST client URL does not match the configured inference endpoint.");
      assertThatThrownBy(() -> AuraOAuth2Feature.postToken(tokenTarget.path("other"), form))
          .hasRootCauseMessage("Aura OAuth URL does not match the configured organization's token endpoint.");
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "https://tenant.example.invalid/other-service/api/v1/test-org/inference",
      "https://tenant.example.invalid/docuware/aura/api/v1/another-org/inference",
      "https://other.example.invalid" + PATH,
      "http://tenant.example.invalid" + PATH,
      "https://tenant.example.invalid:8443" + PATH
  })
  void rejectsOtherDestinations(String uri) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> AuraOAuth2Feature.requireInferenceDestination(URI.create(uri), HOST, ORG));
  }
}
