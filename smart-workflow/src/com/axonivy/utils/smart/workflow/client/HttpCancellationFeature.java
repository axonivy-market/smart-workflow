package com.axonivy.utils.smart.workflow.client;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.util.Arrays;
import java.util.function.Function;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;

import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.Feature;
import jakarta.ws.rs.core.FeatureContext;
import jakarta.ws.rs.core.Response;

/**
 * Installs cancellation hooks on Ivy's Apache HttpClient 5 REST client and releases each exchange's
 * registration as soon as its response body is consumed or closed.
 */
public final class HttpCancellationFeature implements Feature {

  private static final ScopedValue<Exchange> CURRENT_EXCHANGE = ScopedValue.newInstance();

  /**
   * Both clients buffer their responses. Close the response before releasing its cancellation
   * handle, even if reading the entity fails. Apache returns at headers, before the body is read.
   */
  public static <T> T execute(WebTarget target, URI uri, Function<Invocation.Builder, Response> send,
      Function<Response, T> read) {
    var run = AgentExecutionRegistry.current().orElse(null);
    if (run != null) {
      run.checkNotStopped();
      if (!target.getConfiguration().isRegistered(HttpCancellationFeature.class)) {
        throw new IllegalStateException("Agent REST client requires HttpCancellationFeature");
      }
    }
    var request = target.request().property(UriOverrideFilter.URI_PROPERTY, uri);
    try (var exchange = new Exchange(run);
        var response = ScopedValue.where(CURRENT_EXCHANGE, exchange).call(() -> send.apply(request))) {
      if (run != null && exchange.registration == null) {
        throw new IllegalStateException("Apache HTTP cancellation interceptor did not run");
      }
      return read.apply(response);
    } catch (RuntimeException ex) {
      throw unwrap(ex);
    }
  }

  public static RuntimeException unwrap(RuntimeException failure) {
    return AgentExecutionRegistry.findStopException(failure).orElse(failure);
  }

  public static boolean isStopped(Throwable throwable) {
    return AgentExecutionRegistry.findStopException(throwable).isPresent();
  }

  @Override
  public boolean configure(FeatureContext context) {
    try {
      context.register(ApacheExecBridge.createConfigurator(context.getClass().getClassLoader()));
      return true;
    } catch (ReflectiveOperationException | RuntimeException ex) {
      throw new IllegalStateException(
          "Failed to configure HTTP cancellation feature for connector " + ApacheExecBridge.CONFIGURATOR_CLASS, ex);
    }
  }

  private static final class Exchange implements AutoCloseable {
    private final AgentExecution execution;
    private AgentExecution.Registration registration;

    Exchange(AgentExecution execution) {
      this.execution = execution;
    }

    void track(Runnable cancel) {
      if (execution != null) {
        close();
        registration = execution.attach(cancel);
      }
    }

    @Override
    public void close() {
      if (registration != null) {
        registration.close();
      }
    }
  }

  /**
   * Reflective bridge to Jersey's Apache HttpClient 5 connector.
   * Kept free of compile-time {@code org.glassfish.jersey.*} and {@code org.apache.hc.*} types
   * because Ivy's OSGi project classloader isolates those bundles from project code.
   */
  record ApacheExecBridge(Field originalRequest, Method cancel, Method proceed) {
    static final String CONFIGURATOR_CLASS =
        "org.glassfish.jersey.apache5.connector.Apache5HttpClientBuilderConfigurator";
    private static final String CANCELLABLE_CLASS =
        "org.apache.hc.core5.concurrent.Cancellable";
    private static final String INTERCEPTOR_NAME = "smart-workflow-cancellation";

    static Object createConfigurator(ClassLoader jerseyLoader) throws ReflectiveOperationException {
      var configuratorType = jerseyLoader.loadClass(CONFIGURATOR_CLASS);
      return newProxy(configuratorType, "configure", args -> configureBuilder(args[0]));
    }

    static Object configureBuilder(Object builder) {
      String connector = builder == null ? "null" : builder.getClass().getName();
      try {
        if (builder == null) {
          throw new IllegalArgumentException("Apache HTTP client builder must not be null");
        }
        var addInterceptor = findMethod(builder.getClass(), "addExecInterceptorFirst", 2);
        var handlerType = addInterceptor.getParameterTypes()[1];
        var bridge = bind(builder.getClass().getClassLoader(), handlerType);
        var interceptor = newProxy(handlerType, "execute", bridge::intercept);
        addInterceptor.invoke(builder, INTERCEPTOR_NAME, interceptor);
        return builder;
      } catch (ReflectiveOperationException | RuntimeException ex) {
        throw new IllegalStateException(
            "Failed to install HTTP cancellation interceptor for connector " + connector, ex);
      }
    }

    private static ApacheExecBridge bind(ClassLoader apacheLoader, Class<?> handlerType)
        throws ReflectiveOperationException {
      var params = findMethod(handlerType, "execute", 3).getParameterTypes();
      var originalRequest = params[1].getField("originalRequest");
      var cancel = apacheLoader.loadClass(CANCELLABLE_CLASS).getMethod("cancel");
      var proceed = params[2].getMethod("proceed", params[0], params[1]);
      return new ApacheExecBridge(originalRequest, cancel, proceed);
    }

    Object intercept(Object[] args) throws Throwable {
      var request = args[0];
      var scope = args[1];
      var chain = args[2];

      if (CURRENT_EXCHANGE.isBound()) {
        var cancellableRequest = originalRequest.get(scope);
        CURRENT_EXCHANGE.get().track(() -> cancelRequest(cancellableRequest));
      }
      try {
        return proceed.invoke(chain, request, scope);
      } catch (InvocationTargetException ex) {
        throw ex.getCause();
      }
    }

    private void cancelRequest(Object request) {
      try {
        cancel.invoke(request);
      } catch (ReflectiveOperationException ex) {
        throw new IllegalStateException("Failed to cancel Apache HTTP request", ex);
      }
    }

    private static Method findMethod(Class<?> type, String name, int parameterCount)
        throws NoSuchMethodException {
      return Arrays.stream(type.getMethods())
          .filter(m -> m.getName().equals(name) && m.getParameterCount() == parameterCount)
          .findFirst()
          .orElseThrow(() -> new NoSuchMethodException(type.getName() + "." + name + "/" + parameterCount));
    }

    private static Object newProxy(Class<?> contract, String targetMethod, ProxyTarget target) {
      return Proxy.newProxyInstance(contract.getClassLoader(), new Class<?>[] {contract}, (proxy, method, args) -> {
        if (method.getDeclaringClass() == Object.class) {
          return switch (method.getName()) {
            case "toString" -> INTERCEPTOR_NAME;
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            default -> throw new UnsupportedOperationException(method.getName());
          };
        }
        if (method.isDefault()) {
          return InvocationHandler.invokeDefault(proxy, method, args);
        }
        if (!method.getName().equals(targetMethod)) {
          throw new UnsupportedOperationException("Unexpected method on " + contract.getName() + ": " + method);
        }
        return target.invoke(args);
      });
    }

    @FunctionalInterface
    private interface ProxyTarget {
      Object invoke(Object[] args) throws Throwable;
    }
  }
}
