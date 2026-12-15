package com.axonivy.utils.smart.workflow.client;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.glassfish.jersey.apache5.connector.Apache5HttpClientBuilderConfigurator;

import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.Feature;
import jakarta.ws.rs.core.FeatureContext;

/** Installs one interceptor on Ivy's client. Only requests tagged by HttpAttempt participate. */
public final class HttpCancellationFeature implements Feature {
  @Override
  public boolean configure(FeatureContext context) {
    context.register(new Adapter(), Priorities.AUTHENTICATION);
    return true;
  }

  private static final class Adapter implements ClientRequestFilter, Apache5HttpClientBuilderConfigurator {
    @Override
    public void filter(ClientRequestContext request) {
      if (request.getProperty(HttpAttempt.PROPERTY) instanceof HttpAttempt attempt) {
        request.setUri(attempt.uri);
      }
    }

    @Override
    public HttpClientBuilder configure(HttpClientBuilder builder) {
      try {
        installInterceptor(builder);
        return builder;
      } catch (ReflectiveOperationException ex) {
        throw new IllegalStateException("Failed to register Apache HTTP cancellation interceptor", ex);
      }
    }
  }

  // Ivy's project classloader cannot import org.apache.hc.* on OSGi. Resolve Apache's
  // public API once per client through the builder's bundle, keeping the bridge untyped.
  private static void installInterceptor(Object builder) throws ReflectiveOperationException {
    var loader = builder.getClass().getClassLoader();
    var handler = loader.loadClass("org.apache.hc.client5.http.classic.ExecChainHandler");
    var chain = loader.loadClass("org.apache.hc.client5.http.classic.ExecChain");
    var scope = loader.loadClass("org.apache.hc.client5.http.classic.ExecChain$Scope");
    var request = loader.loadClass("org.apache.hc.core5.http.ClassicHttpRequest");
    var cancellable = loader.loadClass("org.apache.hc.core5.concurrent.Cancellable");
    var clientContext = scope.getField("clientContext");
    var originalRequest = scope.getField("originalRequest");
    var getAttribute = clientContext.getType().getMethod("getAttribute", String.class);
    var cancel = cancellable.getMethod("cancel");
    var proceed = chain.getMethod("proceed", request, scope);

    var interceptor = Proxy.newProxyInstance(loader, new Class<?>[] {handler}, (proxy, method, args) -> {
      if (method.getDeclaringClass() == Object.class) {
        return switch (method.getName()) {
          case "toString" -> "smart-workflow-cancellation";
          case "hashCode" -> System.identityHashCode(proxy);
          case "equals" -> proxy == args[0];
          default -> throw new UnsupportedOperationException(method.getName());
        };
      }
      // ExecChainHandler.execute(request, scope, chain) runs before acquiring a connection.
      var context = clientContext.get(args[1]);
      var jersey = context == null ? null : getAttribute.invoke(context, "JerseyRequestAttribute");
      if (jersey instanceof ClientRequestContext client
          && client.getProperty(HttpAttempt.PROPERTY) instanceof HttpAttempt attempt) {
        var original = cancellable.cast(originalRequest.get(args[1]));
        attempt.attach(() -> cancelRequest(cancel, original));
      }
      try {
        return proceed.invoke(args[2], args[0], args[1]);
      } catch (InvocationTargetException ex) {
        throw ex.getCause();
      }
    });
    builder.getClass().getMethod("addExecInterceptorFirst", String.class, handler)
        .invoke(builder, "smart-workflow-cancellation", interceptor);
  }

  private static void cancelRequest(Method cancel, Object request) {
    try {
      cancel.invoke(request);
    } catch (ReflectiveOperationException ex) {
      throw new IllegalStateException("Failed to cancel Apache HTTP request", ex);
    }
  }
}
