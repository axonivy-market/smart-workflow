package com.axonivy.utils.smart.workflow.client;

import java.net.URI;

import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.client.WebTarget;

/**
 * Overrides the default URI configured in {@code rest-clients.yaml} with a per-request target URI
 * stored in {@link #URI_PROPERTY}. Registered once per {@link WebTarget} so repeated or concurrent
 * requests remain thread-safe and do not accumulate filter instances.
 */
public final class UriOverrideFilter implements ClientRequestFilter {

  public static final String URI_PROPERTY = UriOverrideFilter.class.getName() + ".uri";
  public static final UriOverrideFilter INSTANCE = new UriOverrideFilter();

  private UriOverrideFilter() {}

  public static WebTarget register(WebTarget target) {
    synchronized (target) {
      if (!target.getConfiguration().isRegistered(UriOverrideFilter.class)) {
        return target.register(INSTANCE, Priorities.AUTHENTICATION);
      }
      return target;
    }
  }

  @Override
  public void filter(ClientRequestContext context) {
    if (context.getProperty(URI_PROPERTY) instanceof URI uri) {
      context.setUri(uri);
    }
  }
}
