package com.axonivy.utils.smart.workflow.client;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ServerSocketFactory;
import javax.net.ssl.SSLServerSocket;

class StalledProvider implements AutoCloseable {
  private static final String BODY = """
      {"id":"local","object":"chat.completion","created":1755166389,"model":"gpt-4.1-mini",
       "choices":[{"index":0,"message":{"role":"assistant","content":"fresh"},"finish_reason":"stop"}],
       "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
      """;
  private final int[] statuses;
  private final int stalls;
  private final ServerSocket listener;
  private final Thread server;
  private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();
  private volatile boolean released;
  private volatile Throwable failure;
  volatile long accepted;
  volatile String requestLine;
  volatile boolean authenticated;
  final CountDownLatch stalled;
  final CountDownLatch aborted;
  final AtomicInteger requests = new AtomicInteger();
  final CompletableFuture<Void> ready = new CompletableFuture<>();
  final CompletableFuture<Long> disconnected = new CompletableFuture<>();

  StalledProvider(boolean partial) throws IOException {
    this(partial, ServerSocketFactory.getDefault());
  }

  StalledProvider(boolean partial, ServerSocketFactory sockets) throws IOException {
    this(partial, sockets, 1);
  }

  StalledProvider(boolean partial, ServerSocketFactory sockets, int stalls, int... statuses) throws IOException {
    this.stalls = stalls;
    stalled = new CountDownLatch(stalls);
    aborted = new CountDownLatch(stalls);
    this.statuses = statuses.clone();
    listener = sockets.createServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
    server = Thread.ofVirtual().start(() -> {
      try {
        while (!listener.isClosed()) {
          // Keep accepting while the first exchange stalls so concurrent retries count.
          var socket = listener.accept();
          accepted = System.nanoTime();
          handlers.execute(() -> {
            try (socket) {
              respond(socket, partial);
            } catch (Throwable ex) {
              failure = ex;
              ready.completeExceptionally(ex);
            }
          });
        }
      } catch (Throwable ex) {
        if (!(ex instanceof SocketException && listener.isClosed())) {
          failure = ex;
          ready.completeExceptionally(ex);
        }
      }
    });
  }

  String url() {
    return (listener instanceof SSLServerSocket ? "https" : "http") + "://127.0.0.1:" + listener.getLocalPort();
  }

  private void respond(Socket socket, boolean partial) throws IOException {
    socket.setSoTimeout(3000);
    var input = new DataInputStream(socket.getInputStream());
    var header = new StringBuilder();
    while (!header.toString().endsWith("\r\n\r\n")) {
      header.append((char) input.readUnsignedByte());
    }
    requestLine = header.toString().lines().findFirst().orElseThrow();
    authenticated = header.toString().lines().anyMatch("Authorization: Bearer fixture"::equalsIgnoreCase);
    var length = header.toString().lines().map(String::toLowerCase)
        .filter(line -> line.startsWith("content-length:"))
        .mapToInt(line -> Integer.parseInt(line.split(":")[1].trim())).findFirst().orElseThrow();
    input.skipNBytes(length);
    var output = socket.getOutputStream();
    int number = requests.incrementAndGet();
    int status = number <= statuses.length ? statuses[number - 1] : 200;
    String body = status == 200 ? BODY : "{\"error\":{\"message\":\"fixture failure " + status + "\",\"code\":\"unavailable\"}}";
    var headers = "HTTP/1.1 " + status + " Fixture\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
        + body.length() + "\r\n\r\n";
    var response = headers + body;
    if (number <= stalls) {
      int sent = partial ? headers.length() + 20 : 0;
      output.write(response.substring(0, sent).getBytes(US_ASCII));
      output.flush();
      response = response.substring(sent);
      socket.setSoTimeout(100);
      ready.complete(null);
      stalled.countDown();
      while (!released) {
        try {
          if (input.read() != -1) {
            throw new IOException("Unexpected pipelined request");
          }
        } catch (SocketTimeoutException waiting) {
          continue;
        } catch (SocketException reset) {
          if (!"Connection reset".equals(reset.getMessage())) {
            throw reset;
          }
        }
        disconnected.complete(System.nanoTime());
        aborted.countDown();
        return;
      }
    }
    ready.complete(null);
    output.write(response.getBytes(US_ASCII));
    output.flush();
  }

  void release() {
    released = true;
  }

  @Override
  public void close() throws Exception {
    release();
    listener.close();
    server.join(5000);
    handlers.shutdown();
    assertThat(handlers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
    assertThat(server.isAlive()).isFalse();
    assertThat(failure).isNull();
  }
}
