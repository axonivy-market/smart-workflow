package com.axonivy.utils.smart.workflow.client;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.apache.commons.lang3.exception.ExceptionUtils;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

import ch.ivyteam.ivy.environment.Ivy;
import jakarta.ws.rs.core.Feature;
import jakarta.ws.rs.core.FeatureContext;

/** Cancels active agent HTTP requests on Ivy's shared REST client when {@code stopAll()} runs. */
public final class HttpCancellationFeature implements Feature {
  private static final ScopedValue<Chat> CURRENT = ScopedValue.newInstance();
  private static final Set<Chat> ACTIVE = new HashSet<>();

  private static final class Chat {
    final long application;
    final List<Runnable> requests = new ArrayList<>();
    volatile String stopReason;

    Chat(long application) {
      this.application = application;
    }

    void check() {
      if (stopReason != null) {
        throw new CircuitBreakerOpenException(stopReason);
      }
    }
  }

  public static <T> T chat(long application, Supplier<T> call) {
    var chat = new Chat(application);
    synchronized (ACTIVE) {
      ACTIVE.add(chat);
    }
    T result;
    try {
      result = ScopedValue.where(CURRENT, chat).call(call::get);
    } catch (RuntimeException ex) {
      chat.check();
      throw ex;
    } finally {
      synchronized (ACTIVE) {
        ACTIVE.remove(chat);
      }
    }
    chat.check();
    return result;
  }

  public static void stopAll(long application, String reason) {
    var pending = new ArrayList<Runnable>();
    synchronized (ACTIVE) {
      for (var chat : ACTIVE) {
        if (chat.application == application) {
          chat.stopReason = reason;
          pending.addAll(chat.requests);
          chat.requests.clear();
        }
      }
    }
    for (var cancel : pending) {
      try {
        cancel.run();
      } catch (RuntimeException ex) {
        Ivy.log().warn("Failed to cancel active HTTP request", ex);
      }
    }
  }

  public static RuntimeException unwrap(RuntimeException failure) {
    if (CURRENT.isBound()) {
      CURRENT.get().check();
    }
    var stop = ExceptionUtils.throwableOfType(failure, CircuitBreakerOpenException.class);
    return stop != null ? stop : failure;
  }

  private static Runnable attach(Runnable cancel) {
    var chat = CURRENT.get();
    synchronized (ACTIVE) {
      chat.check();
      chat.requests.add(cancel);
    }
    return cancel;
  }

  private static void detach(Runnable cancel) {
    if (cancel == null || !CURRENT.isBound()) {
      return;
    }
    var chat = CURRENT.get();
    synchronized (ACTIVE) {
      chat.requests.remove(cancel);
    }
  }

  @Override
  public boolean configure(FeatureContext context) {
    try {
      context.register(ApacheExecBridge.createConfigurator(context.getClass().getClassLoader()));
      return true;
    } catch (ReflectiveOperationException ex) {
      Ivy.log().warn("In-flight HTTP socket cancellation is unavailable on this REST client connector", ex);
      return false;
    }
  }

  /**
   * Reflective bridge to Jersey's Apache HttpClient 5 connector.
   * <p>
   * Kept free of compile-time {@code org.glassfish.jersey.*} and {@code org.apache.hc.*} types
   * because Ivy's OSGi project classloader isolates those bundles from project code.
   */
  private record ApacheExecBridge(Field originalRequest, Method cancel, Method proceed) {
    private static final String CONFIGURATOR_CLASS =
        "org.glassfish.jersey.apache5.connector.Apache5HttpClientBuilderConfigurator";
    private static final String CANCELLABLE_CLASS =
        "org.apache.hc.core5.concurrent.Cancellable";
    private static final String INTERCEPTOR_NAME = "smart-workflow-cancellation";

    static Object createConfigurator(ClassLoader jerseyLoader) throws ReflectiveOperationException {
      var configuratorType = jerseyLoader.loadClass(CONFIGURATOR_CLASS);
      return newProxy(configuratorType, "configure", args -> configureBuilder(args[0]));
    }

    private static Object configureBuilder(Object builder) {
      try {
        var addInterceptor = findMethod(builder.getClass(), "addExecInterceptorFirst", 2);
        var handlerType = addInterceptor.getParameterTypes()[1];
        var bridge = bind(builder.getClass().getClassLoader(), handlerType);
        var interceptor = newProxy(handlerType, "execute", bridge::intercept);
        addInterceptor.invoke(builder, INTERCEPTOR_NAME, interceptor);
      } catch (ReflectiveOperationException ex) {
        Ivy.log().warn("Failed to install Apache HTTP cancellation interceptor", ex);
      }
      return builder;
    }

    private static ApacheExecBridge bind(ClassLoader apacheLoader, Class<?> handlerType)
        throws ReflectiveOperationException {
      // ExecChainHandler.execute(ClassicHttpRequest request, ExecChain.Scope scope, ExecChain chain)
      var execute = findMethod(handlerType, "execute", 3);
      var params = execute.getParameterTypes();
      var requestType = params[0];
      var scopeType = params[1];
      var chainType = params[2];

      var originalRequest = scopeType.getField("originalRequest");
      var cancel = apacheLoader.loadClass(CANCELLABLE_CLASS).getMethod("cancel");
      var proceed = chainType.getMethod("proceed", requestType, scopeType);
      return new ApacheExecBridge(originalRequest, cancel, proceed);
    }

    private Object intercept(Object[] args) throws Throwable {
      var request = args[0];
      var scope = args[1];
      var chain = args[2];

      Runnable registered = null;
      if (CURRENT.isBound()) {
        var cancellableRequest = originalRequest.get(scope);
        registered = attach(() -> cancelRequest(cancellableRequest));
      }
      try {
        return proceed.invoke(chain, request, scope);
      } catch (InvocationTargetException ex) {
        detach(registered);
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
