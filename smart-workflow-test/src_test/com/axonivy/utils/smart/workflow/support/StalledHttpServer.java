package com.axonivy.utils.smart.workflow.support;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Raw-socket HTTP fixture used strictly for proving transport cancellation before response headers
 * arrive or mid-stream while reading a partial response body.
 */
public final class StalledHttpServer implements AutoCloseable {

  private static final String OK_BODY = """
      {"id":"resp_1","object":"response","created_at":1,"status":"completed","model":"gpt-4.1-mini",
       "output":[{"id":"msg_1","type":"message","status":"completed","role":"assistant",
         "content":[{"type":"output_text","annotations":[],"text":"fresh"}]}],
       "usage":{"input_tokens":1,"output_tokens":1,"total_tokens":2}}
      """;

  private final boolean partial;
  private final ServerSocket listener;
  private final CountDownLatch stalled = new CountDownLatch(1);
  private final CountDownLatch aborted = new CountDownLatch(1);
  private final AtomicInteger requests = new AtomicInteger();
  private volatile boolean released;

  /** Only the first request stalls. Subsequent requests receive the complete response. */
  public StalledHttpServer(boolean partialBody) throws IOException {
    this.partial = partialBody;
    this.listener = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
    Thread.ofVirtual().start(() -> {
      while (!listener.isClosed()) {
        try {
          var socket = listener.accept();
          Thread.ofVirtual().start(() -> handle(socket));
        } catch (IOException ignored) {
          break;
        }
      }
    });
  }

  public String url() {
    return "http://127.0.0.1:" + listener.getLocalPort();
  }

  public boolean awaitStalled(long timeout, TimeUnit unit) throws InterruptedException {
    return stalled.await(timeout, unit);
  }

  public boolean awaitAborted(long timeout, TimeUnit unit) throws InterruptedException {
    return aborted.await(timeout, unit);
  }

  public boolean isAborted() {
    return aborted.getCount() == 0;
  }

  public int requestCount() {
    return requests.get();
  }

  public void release() {
    released = true;
  }

  private void handle(Socket socket) {
    try (socket) {
      socket.setSoTimeout(3000);
      var in = readHttpRequest(socket);
      var response = "HTTP/1.1 200 OK"
          + "\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
          + OK_BODY.length() + "\r\n\r\n" + OK_BODY;
      var out = socket.getOutputStream();
      if (requests.incrementAndGet() == 1) {
        int split = partial ? response.indexOf("\r\n\r\n") + 20 : 0;
        out.write(response.substring(0, split).getBytes(US_ASCII));
        out.flush();
        response = response.substring(split);
        socket.setSoTimeout(100);
        stalled.countDown();
        while (!released) {
          try {
            if (in.read() == -1) {
              aborted.countDown();
              return;
            }
          } catch (SocketTimeoutException waiting) {
            continue;
          } catch (SocketException reset) {
            aborted.countDown();
            return;
          }
        }
      }
      out.write(response.getBytes(US_ASCII));
      out.flush();
    } catch (IOException ignored) {
    }
  }

  private static DataInputStream readHttpRequest(Socket socket) throws IOException {
    var in = new DataInputStream(socket.getInputStream());
    var headers = new StringBuilder();
    while (!headers.toString().endsWith("\r\n\r\n")) {
      headers.append((char) in.readUnsignedByte());
    }
    int contentLength = headers.toString().lines().map(String::toLowerCase)
        .filter(line -> line.startsWith("content-length:"))
        .mapToInt(line -> Integer.parseInt(line.split(":")[1].trim()))
        .findFirst()
        .orElse(0);
    in.skipNBytes(contentLength);
    return in;
  }

  @Override
  public void close() throws IOException {
    release();
    listener.close();
  }
}
