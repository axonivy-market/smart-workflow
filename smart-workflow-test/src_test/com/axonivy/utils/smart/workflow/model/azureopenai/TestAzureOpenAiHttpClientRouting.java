package com.axonivy.utils.smart.workflow.model.azureopenai;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URL;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.client.SmartAzureHttpClient;
import com.axonivy.utils.smart.workflow.support.HttpClientTestSupport;
import com.azure.core.http.HttpHeaderName;
import com.azure.core.http.HttpMethod;
import com.azure.core.http.HttpRequest;
import com.azure.core.http.HttpResponse;
import com.azure.core.util.Context;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.test.RestResourceTest;
import jakarta.ws.rs.core.Response;

/**
 * Drives a real request through {@link SmartAzureHttpClient} against the
 * in-engine
 * {@link MockOpenAI} resource, verifying that Azure-OpenAI traffic is routed
 * through
 * Ivy's REST client (the source of engine-cockpit tracing) and that the Azure
 * {@code HttpClient} error contract (return, don't throw) is honoured.
 */
@RestResourceTest
public class TestAzureOpenAiHttpClientRouting {

  @Test
  void request_routesThroughIvyRestClient() throws Exception {
    MockOpenAI.defineChat(_ -> Response.ok().entity("{\"ok\":true}").build());

    HttpResponse response = send("{\"hello\":\"world\"}");

    assertThat(response.getStatusCode()).isEqualTo(200);
    assertThat(response.getBodyAsString().block()).contains("\"ok\":true");
  }

  @Test
  void errorStatus_isReturnedNotThrown() throws Exception {
    // Azure's pipeline (retry policy + exception mapper) inspects the status code,
    // so the bridge must surface non-2xx responses instead of throwing.
    MockOpenAI.defineChat(_ -> Response.status(429).entity("{\"error\":\"rate limited\"}").build());

    HttpResponse response = send("{\"hello\":\"world\"}");

    assertThat(response.getStatusCode()).isEqualTo(429);
    assertThat(response.getBodyAsString().block()).contains("rate limited");
  }

  @Test
  void reusedTargetRoutesConcurrentRequestsWithoutAccumulatingFilters() throws Exception {
    var target = Ivy.rest().client("langChain");
    var firstClient = new SmartAzureHttpClient(target);
    int filters = target.getConfiguration().getInstances().size();
    var secondClient = new SmartAzureHttpClient(target);
    HttpClientTestSupport.verifyConcurrentRouting(
        url -> echoPost(firstClient, url),
        url -> echoPost(secondClient, url));
    assertThat(target.getConfiguration().getInstances()).hasSize(filters);
  }

  private static String echoPost(SmartAzureHttpClient client, String url) {
    var request = new HttpRequest(HttpMethod.POST, url)
        .setHeader(HttpHeaderName.fromString("X-Requested-By"), "ivy")
        .setBody("{}");
    return client.sendSync(request, Context.NONE).getBodyAsString().block();
  }

  private static HttpResponse send(String body) throws Exception {
    var client = new SmartAzureHttpClient(Ivy.rest().client("mockClient"));
    URL url = URI.create(OpenAiTestClient.localMockApiUrl("azureTest") + "/chat/completions").toURL();
    var request = new HttpRequest(HttpMethod.POST, url)
        .setHeader(HttpHeaderName.CONTENT_TYPE, "application/json")
        // Ivy's REST API rejects POSTs without this CSRF header; real Azure endpoints
        // don't need it.
        .setHeader(HttpHeaderName.fromString("X-Requested-By"), "ivy")
        .setBody(body);
    return client.sendSync(request, Context.NONE);
  }
}
