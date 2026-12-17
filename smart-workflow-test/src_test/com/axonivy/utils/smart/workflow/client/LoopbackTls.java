package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocketFactory;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;

/** Short-lived loopback TLS fixture for verifying HTTPS cancellation through Ivy's REST client. */
record LoopbackTls(SSLServerSocketFactory sockets, Path trustStore) {
  static LoopbackTls create(Path directory) throws Exception {
    var keys = directory.resolve("server.p12");
    var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
    var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "local",
        "-keystore", keys.toString(), "-storepass", "fixture", "-keyalg", "EC",
        "-dname", "CN=localhost", "-ext", "SAN=IP:127.0.0.1", "-validity", "1").start();
    if (!process.waitFor(10, SECONDS)) {
      process.destroyForcibly();
      throw new IllegalStateException("Timed out creating test certificate");
    }
    if (process.exitValue() != 0) {
      throw new IllegalStateException(new String(process.getErrorStream().readAllBytes()));
    }
    var password = "fixture".toCharArray();
    var identity = KeyStore.getInstance(keys.toFile(), password);
    var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    managers.init(identity, password);
    var context = SSLContext.getInstance("TLS");
    context.init(managers.getKeyManagers(), null, null);

    var trust = KeyStore.getInstance("JKS");
    trust.load(null, null);
    trust.setCertificateEntry("local", identity.getCertificate("local"));
    var file = directory.resolve("trust.jks");
    try (var out = Files.newOutputStream(file)) {
      trust.store(out, password);
    }
    return new LoopbackTls(context.getServerSocketFactory(), file);
  }

  void configure(AppFixture fixture, String url) {
    // Ivy constructs and caches the SSL context on first use of this client configuration.
    String key = "javax.net.ssl.trustStore";
    String previous = System.setProperty(key, trustStore.toString());
    try {
      fixture.config("RestClients.langChain.Url", url);
      Ivy.rest().client("langChain");
    } finally {
      if (previous == null) {
        System.clearProperty(key);
      } else {
        System.setProperty(key, previous);
      }
    }
  }
}
