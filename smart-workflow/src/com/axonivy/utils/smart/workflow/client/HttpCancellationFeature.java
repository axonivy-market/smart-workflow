package com.axonivy.utils.smart.workflow.client;

import java.lang.reflect.Field;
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

/** Installs a single stateless adapter on Ivy's named Jersey client. */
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
      // On Ivy's OSGi engine, IvyProjectClassLoader does not import org.apache.hc.*.
      // Keep the method body free of Apache bytecode references and resolve everything
      // through the builder's own OSGi bundle classloader.
      Object target = builder;
      try {
        ClassLoader hcLoader = target.getClass().getClassLoader();
        Class<?> handlerType = hcLoader.loadClass("org.apache.hc.client5.http.classic.ExecChainHandler");
        Class<?> chainType = hcLoader.loadClass("org.apache.hc.client5.http.classic.ExecChain");
        Class<?> scopeType = hcLoader.loadClass("org.apache.hc.client5.http.classic.ExecChain$Scope");
        Class<?> requestType = hcLoader.loadClass("org.apache.hc.core5.http.ClassicHttpRequest");
        Class<?> cancellableType = hcLoader.loadClass("org.apache.hc.core5.concurrent.Cancellable");

        Field clientContextField = scopeType.getField("clientContext");
        Field originalRequestField = scopeType.getField("originalRequest");
        Method getAttribute = clientContextField.getType().getMethod("getAttribute", String.class);
        Method cancel = cancellableType.getMethod("cancel");
        Method proceed = chainType.getMethod("proceed", requestType, scopeType);

        Object interceptor = Proxy.newProxyInstance(hcLoader, new Class<?>[] {handlerType}, (proxy, method, args) -> {
          if (method.getDeclaringClass() == Object.class) {
            return switch (method.getName()) {
              case "toString" -> "smart-workflow-cancellation";
              case "hashCode" -> System.identityHashCode(proxy);
              case "equals" -> proxy == args[0];
              default -> method.invoke(this, args);
            };
          }
          Object request = args[0];
          Object scope = args[1];
          Object chain = args[2];
          Object clientContext = clientContextField.get(scope);
          Object jersey = clientContext == null ? null : getAttribute.invoke(clientContext, "JerseyRequestAttribute");
          if (jersey instanceof ClientRequestContext context
              && context.getProperty(HttpAttempt.PROPERTY) instanceof HttpAttempt attempt) {
            Object original = originalRequestField.get(scope);
            if (!cancellableType.isInstance(original)) {
              throw new IllegalStateException("Apache request does not support cancellation");
            }
            attempt.attach(() -> {
              try {
                cancel.invoke(original);
              } catch (ReflectiveOperationException ex) {
                Throwable cause = ex instanceof InvocationTargetException ite && ite.getCause() != null
                    ? ite.getCause() : ex;
                if (cause instanceof RuntimeException runtime) {
                  throw runtime;
                }
                throw new IllegalStateException("Failed to cancel Apache HTTP request", cause);
              }
            });
          }
          try {
            return proceed.invoke(chain, request, scope);
          } catch (InvocationTargetException ex) {
            throw ex.getTargetException();
          }
        });

        Method addFirst = target.getClass().getMethod("addExecInterceptorFirst", String.class, handlerType);
        addFirst.invoke(target, "smart-workflow-cancellation", interceptor);
        return builder;
      } catch (ReflectiveOperationException ex) {
        throw new IllegalStateException("Failed to register Apache HTTP cancellation interceptor", ex);
      }
    }
  }
}
