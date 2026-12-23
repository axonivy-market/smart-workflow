package com.axonivy.utils.smart.workflow.support;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

import com.axonivy.utils.ai.mock.MockOpenAI;

public final class HttpClientTestSupport {

  private HttpClientTestSupport() {}

  public static void verifyConcurrentRouting(Function<String, String> first, Function<String, String> second)
      throws Exception {
    String base = MockOpenAI.echoBaseUrl();
    assertThat(first.apply(base + "/one?a=1")).isEqualTo("/one?a=1");
    assertThat(second.apply(base + "/two?b=2")).isEqualTo("/two?b=2");

    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var requests = new ArrayList<Future<?>>();
      for (int i = 0; i < 16; i++) {
        String path = "/route?index=" + i;
        var post = i % 2 == 0 ? first : second;
        requests.add(pool.submit(() -> assertThat(post.apply(base + path)).isEqualTo(path)));
      }
      for (var request : requests) {
        request.get(5, SECONDS);
      }
    }
  }
}
