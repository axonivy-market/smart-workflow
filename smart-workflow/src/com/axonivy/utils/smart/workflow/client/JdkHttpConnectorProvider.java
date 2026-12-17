package com.axonivy.utils.smart.workflow.client;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.core.Configuration;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status.Family;

import org.glassfish.jersey.client.ClientProperties;
import org.glassfish.jersey.client.ClientRequest;
import org.glassfish.jersey.client.ClientResponse;
import org.glassfish.jersey.client.spi.AsyncConnectorCallback;
import org.glassfish.jersey.client.spi.Connector;
import org.glassfish.jersey.client.spi.ConnectorProvider;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

/**
 * Jersey {@link ConnectorProvider} backed by JDK {@link HttpClient}. Runs synchronously on the
 * caller's Ivy thread (preserving request, session, {@link ScopedValue}, and OpenTelemetry trace
 * context) while supporting immediate socket abort via {@link HttpCancellation}.
 */
public class JdkHttpConnectorProvider implements ConnectorProvider {

  @Override
  public Connector getConnector(Client client, Configuration runtimeConfig) {
    return new JdkHttpConnector(client, runtimeConfig);
  }

  @Override
  public boolean equals(Object obj) {
    return obj != null && getClass() == obj.getClass();
  }

  @Override
  public int hashCode() {
    return getClass().hashCode();
  }

  static final class JdkHttpConnector implements Connector {

    private static final long DEFAULT_READ_TIMEOUT_MS = 30_000L;
    private static final Set<String> DISALLOWED_HEADERS = Set.of(
        "connection", "content-length", "expect", "host", "upgrade");

    private final Client jaxRsClient;
    private final Configuration runtimeConfig;
    private final ConcurrentHashMap<ClientSpec, HttpClient> clients = new ConcurrentHashMap<>();

    JdkHttpConnector(Client jaxRsClient, Configuration runtimeConfig) {
      this.jaxRsClient = jaxRsClient;
      this.runtimeConfig = runtimeConfig;
    }

    @Override
    public ClientResponse apply(ClientRequest request) {
      Runnable detach = null;
      CompletableFuture<HttpResponse<byte[]>> inFlight = null;
      long readTimeoutMs = readTimeoutMs(request);
      try {
        HttpCancellation.checkIfStopped();
        var jdkClient = clientFor(request);
        var jdkRequest = toJdkRequest(request, readTimeoutMs);
        HttpCancellation.checkIfStopped();

        inFlight = jdkClient.sendAsync(jdkRequest, BodyHandlers.ofByteArray());
        var future = inFlight;
        try {
          detach = HttpCancellation.attach(() -> future.cancel(true));
        } catch (RuntimeException stop) {
          future.cancel(true);
          throw stop;
        }

        // JDK HttpRequest.Builder.timeout only guards up to response headers; bound the full
        // exchange (including body reception) on the caller wait as well.
        HttpResponse<byte[]> response = readTimeoutMs > 0
            ? future.get(readTimeoutMs, TimeUnit.MILLISECONDS)
            : future.get();
        HttpCancellation.checkIfStopped();
        return toJerseyResponse(request, response);
      } catch (CircuitBreakerOpenException ex) {
        throw ex;
      } catch (TimeoutException ex) {
        if (inFlight != null) {
          inFlight.cancel(true);
        }
        throw new ProcessingException(
            new HttpTimeoutException("HTTP request timed out after " + readTimeoutMs + " ms"));
      } catch (CancellationException ex) {
        throw new ProcessingException("HTTP request cancelled", ex);
      } catch (ExecutionException ex) {
        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
        throw new ProcessingException(cause);
      } catch (InterruptedException ex) {
        if (inFlight != null) {
          inFlight.cancel(true);
        }
        Thread.currentThread().interrupt();
        throw new ProcessingException(ex);
      } catch (IOException ex) {
        throw new ProcessingException(ex);
      } finally {
        HttpCancellation.detach(detach);
      }
    }

    @Override
    public Future<?> apply(ClientRequest request, AsyncConnectorCallback callback) {
      long readTimeoutMs = readTimeoutMs(request);
      CompletableFuture<HttpResponse<byte[]>> inFlight;
      try {
        HttpCancellation.checkIfStopped();
        var jdkClient = clientFor(request);
        var jdkRequest = toJdkRequest(request, readTimeoutMs);
        HttpCancellation.checkIfStopped();
        inFlight = jdkClient.sendAsync(jdkRequest, BodyHandlers.ofByteArray());
      } catch (Throwable ex) {
        callback.failure(ex instanceof ProcessingException pe ? pe : new ProcessingException(ex));
        return CompletableFuture.completedFuture(null);
      }

      Runnable detach;
      try {
        detach = HttpCancellation.attach(() -> inFlight.cancel(true));
      } catch (RuntimeException stop) {
        inFlight.cancel(true);
        callback.failure(stop);
        return CompletableFuture.completedFuture(null);
      }

      CompletableFuture<HttpResponse<byte[]>> guarded = readTimeoutMs > 0
          ? inFlight.copy().orTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
          : inFlight;

      return guarded.whenComplete((response, error) -> {
        HttpCancellation.detach(detach);
        if (error != null) {
          Throwable cause = error instanceof CompletionException && error.getCause() != null
              ? error.getCause() : error;
          if (cause instanceof TimeoutException) {
            inFlight.cancel(true);
            cause = new HttpTimeoutException("HTTP request timed out after " + readTimeoutMs + " ms");
          }
          callback.failure(new ProcessingException(cause));
        } else {
          callback.response(toJerseyResponse(request, response));
        }
      });
    }

    @Override
    public String getName() {
      return "JDK-HttpClient/" + Runtime.version();
    }

    @Override
    public void close() {
      var snapshot = List.copyOf(clients.values());
      clients.clear();
      snapshot.forEach(HttpClient::close);
    }

    private HttpClient clientFor(ClientRequest request) {
      var spec = specFor(request);
      return clients.computeIfAbsent(spec, this::buildHttpClient);
    }

    private ClientSpec specFor(ClientRequest request) {
      long connectTimeoutMs = longProperty(request, ClientProperties.CONNECT_TIMEOUT, 0L);
      boolean followRedirects = booleanProperty(request, ClientProperties.FOLLOW_REDIRECTS, true);
      Optional<InetSocketAddress> proxy = resolveProxy(request);
      Optional<ProxyCredentials> proxyAuth = proxy.isPresent() ? resolveProxyAuth(request) : Optional.empty();
      return new ClientSpec(connectTimeoutMs, followRedirects, proxy, proxyAuth);
    }

    private HttpClient buildHttpClient(ClientSpec spec) {
      var builder = HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .followRedirects(spec.followRedirects() ? HttpClient.Redirect.NORMAL : HttpClient.Redirect.NEVER);
      if (jaxRsClient != null && jaxRsClient.getSslContext() != null) {
        builder.sslContext(jaxRsClient.getSslContext());
      }
      if (spec.connectTimeoutMs() > 0) {
        builder.connectTimeout(Duration.ofMillis(spec.connectTimeoutMs()));
      }
      spec.proxy().ifPresent(addr -> builder.proxy(ProxySelector.of(addr)));
      spec.proxyAuth().ifPresent(auth -> builder.authenticator(new Authenticator() {
        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
          if (getRequestorType() == RequestorType.PROXY) {
            return new PasswordAuthentication(auth.username(), auth.password().toCharArray());
          }
          return null;
        }
      }));
      return builder.build();
    }

    private long readTimeoutMs(ClientRequest request) {
      return longProperty(request, ClientProperties.READ_TIMEOUT, DEFAULT_READ_TIMEOUT_MS);
    }

    private HttpRequest toJdkRequest(ClientRequest request, long readTimeoutMs) throws IOException {
      // Serialize entity before reading headers so MessageBodyWriters and Ivy's RequestRecorder run first.
      BodyPublisher bodyPublisher = BodyPublishers.noBody();
      if (request.hasEntity()) {
        var buffer = new ByteArrayOutputStream();
        request.setStreamProvider(_ -> buffer);
        request.writeEntity();
        bodyPublisher = BodyPublishers.ofByteArray(buffer.toByteArray());
      }

      URI uri = request.getProperty(UriOverrideFilter.URI_PROPERTY) instanceof URI targetUri
          ? targetUri : request.getUri();
      var builder = HttpRequest.newBuilder(uri)
          .method(request.getMethod(), bodyPublisher);

      if (readTimeoutMs > 0) {
        builder.timeout(Duration.ofMillis(readTimeoutMs));
      }

      request.getStringHeaders().forEach((name, values) -> {
        if (name == null || DISALLOWED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
          return;
        }
        for (String value : values) {
          if (value != null) {
            builder.header(name, value);
          }
        }
      });

      return builder.build();
    }

    private static ClientResponse toJerseyResponse(ClientRequest request, HttpResponse<byte[]> response) {
      var clientResponse = new ClientResponse(new HttpStatus(response.statusCode()), request);
      clientResponse.setResolvedRequestUri(response.uri());
      response.headers().map().forEach((name, values) -> {
        if (name != null && !name.startsWith(":") && values != null) {
          clientResponse.getHeaders().addAll(name, values);
        }
      });
      byte[] body = response.body();
      clientResponse.setEntityStream(new ByteArrayInputStream(body != null ? body : new byte[0]));
      return clientResponse;
    }

    private Object property(ClientRequest request, String name) {
      Object value = request.resolveProperty(name, Object.class);
      if (value == null && runtimeConfig != null) {
        value = runtimeConfig.getProperty(name);
      }
      return value;
    }

    private long longProperty(ClientRequest request, String name, long defaultValue) {
      Object value = property(request, name);
      if (value instanceof Number number) {
        return number.longValue();
      }
      if (value instanceof String text && !text.isBlank()) {
        try {
          return Long.parseLong(text.trim());
        } catch (NumberFormatException ignored) {
          return defaultValue;
        }
      }
      return defaultValue;
    }

    private boolean booleanProperty(ClientRequest request, String name, boolean defaultValue) {
      Object value = property(request, name);
      if (value instanceof Boolean bool) {
        return bool;
      }
      if (value instanceof String text && !text.isBlank()) {
        return Boolean.parseBoolean(text.trim());
      }
      return defaultValue;
    }

    private String stringProperty(ClientRequest request, String name) {
      Object value = property(request, name);
      if (value instanceof String text && !text.isBlank()) {
        return text.trim();
      }
      if (value instanceof URI uri) {
        return uri.toString();
      }
      return null;
    }

    private Optional<InetSocketAddress> resolveProxy(ClientRequest request) {
      String raw = stringProperty(request, ClientProperties.PROXY_URI);
      if (raw == null) {
        return Optional.empty();
      }
      URI uri = URI.create(raw);
      String host = uri.getHost();
      if (host == null || host.isBlank()) {
        return Optional.empty();
      }
      int port = uri.getPort();
      if (port < 0) {
        port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
      }
      return Optional.of(InetSocketAddress.createUnresolved(host, port));
    }

    private Optional<ProxyCredentials> resolveProxyAuth(ClientRequest request) {
      String username = stringProperty(request, ClientProperties.PROXY_USERNAME);
      if (username == null) {
        return Optional.empty();
      }
      Object rawPassword = property(request, ClientProperties.PROXY_PASSWORD);
      String password = rawPassword != null ? rawPassword.toString() : "";
      return Optional.of(new ProxyCredentials(username, password));
    }

    private record ClientSpec(
        long connectTimeoutMs,
        boolean followRedirects,
        Optional<InetSocketAddress> proxy,
        Optional<ProxyCredentials> proxyAuth) {}

    private record ProxyCredentials(String username, String password) {}

    private record HttpStatus(int code) implements Response.StatusType {
      @Override
      public int getStatusCode() {
        return code;
      }

      @Override
      public Family getFamily() {
        return Family.familyOf(code);
      }

      @Override
      public String getReasonPhrase() {
        var known = Response.Status.fromStatusCode(code);
        return known != null ? known.getReasonPhrase() : "";
      }
    }
  }
}
