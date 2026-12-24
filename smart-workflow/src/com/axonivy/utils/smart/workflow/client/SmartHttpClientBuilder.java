package com.axonivy.utils.smart.workflow.client;

import java.time.Duration;

import jakarta.ws.rs.client.WebTarget;

import ch.ivyteam.ivy.environment.Ivy;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;

public class SmartHttpClientBuilder implements HttpClientBuilder {

  private static final String LANG_CHAIN_CLIENT = "langChain";

  private final WebTarget client;
  private final boolean fixedEndpoint;

  public SmartHttpClientBuilder() {
    this.client = Ivy.rest().client(LANG_CHAIN_CLIENT);
    this.fixedEndpoint = false;
  }

  /** Uses the supplied endpoint and its Ivy credentials and timeouts instead of SDK routing and headers. */
  public SmartHttpClientBuilder(WebTarget fixedEndpoint) {
    this.client = fixedEndpoint;
    this.fixedEndpoint = true;
  }

  @Override
  public Duration connectTimeout() {
    return null;
  }

  @Override
  public HttpClientBuilder connectTimeout(Duration timeout) {
    if (!fixedEndpoint) {
      client.property("jersey.config.client.connectTimeout", timeout.toMillis());
    }
    return this;
  }

  @Override
  public Duration readTimeout() {
    return null;
  }

  @Override
  public HttpClientBuilder readTimeout(Duration timeout) {
    if (!fixedEndpoint) {
      client.property("jersey.config.client.readTimeout", timeout.toMillis());
    }
    return this;
  }

  @Override
  public HttpClient build() {
    return new SmartHttpClient(client, fixedEndpoint);
  }

}
