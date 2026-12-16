package io.github.slacknotifier.slack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.slacknotifier.Diagnostics;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

class SlackClientTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final StoredCredentials CREDENTIALS =
      new StoredCredentials("xoxc-token", "xoxd-value/with=padding",
          "device%2Fvalue=+opaque", null, "Mozilla/5.0 TestBrowser/1.0");

  @Test
  void postsToWorkspaceWithSessionCredentials() throws Exception {
    List<URI> uris = new ArrayList<>();
    List<Map<String, String>> forms = new ArrayList<>();
    List<Map<String, String>> headers = new ArrayList<>();
    SlackClient client =
        client(
            (uri, form, requestHeaders) -> {
              uris.add(uri);
              forms.add(form);
              headers.add(requestHeaders);
              return ok("{\"ok\":true,\"user\":\"alice\"}");
            },
            ignored -> {});

    JsonNode result = client.authTest();

    assertEquals("https://acme.slack.com/api/auth.test", uris.getFirst().toString());
    assertEquals("xoxc-token", forms.getFirst().get("token"));
    assertEquals("d=xoxd-value%2Fwith%3Dpadding; dbd=device%2Fvalue=+opaque",
        headers.getFirst().get("Cookie"));
    assertEquals("Mozilla/5.0 TestBrowser/1.0", headers.getFirst().get("User-Agent"));
    assertEquals("https://app.slack.com", headers.getFirst().get("Origin"));
    assertEquals("alice", result.path("user").asText());
  }

  @Test
  void defaultTransportUsesEncodedPostFormAndCookieHeader() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/api/chat.postMessage",
        exchange -> {
          calls.incrementAndGet();
          assertEquals("d=xoxd-value%2Fwith%3Dpadding; dbd=device%2Fvalue=+opaque",
              exchange.getRequestHeaders().getFirst("Cookie"));
          assertEquals(CREDENTIALS.userAgent(), exchange.getRequestHeaders().getFirst("User-Agent"));
          assertEquals("https://app.slack.com", exchange.getRequestHeaders().getFirst("Origin"));
          assertTrue(
              exchange.getRequestHeaders().getFirst("Content-Type").startsWith("application/x-www-form-urlencoded"));
          String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          assertTrue(form.contains("token=xoxc-token"));
          assertTrue(form.contains("channel=C123"));
          assertTrue(form.contains("text=hello+world"));
          byte[] response = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    server.start();
    try {
      SlackClient client =
          new SlackClient(
              "https://acme.slack.com", CREDENTIALS,
              (uri, form, headers) -> SlackClient.httpPost(
                  URI.create("http://127.0.0.1:" + server.getAddress().getPort() + uri.getPath()),
                  form, headers),
              ignored -> {});
      assertTrue(client.postMessage("C123", "hello world").path("ok").asBoolean());
      assertEquals(1, calls.get());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void rejectsUntrustedWorkspaceUrlsBeforeSendingCredentials() {
    assertThrows(IllegalArgumentException.class,
        () -> new SlackClient("http://acme.slack.com", CREDENTIALS));
    assertThrows(IllegalArgumentException.class,
        () -> new SlackClient("https://slack.com.example.org", CREDENTIALS));
    for (String url : List.of("https://app.slack.com", "https://slack.com",
        "https://acme.slack.com:443", "https://acme.slack.com/api",
        "https://acme.slack.com?redirect=elsewhere", "https://acme.slack.com#fragment")) {
      assertThrows(IllegalArgumentException.class, () -> new SlackClient(url, CREDENTIALS), url);
    }
  }

  @Test
  void sendsChannelAndTextForMessages() throws Exception {
    List<Map<String, String>> forms = new ArrayList<>();
    SlackClient client =
        client(
            (uri, form, headers) -> {
              forms.add(form);
              return ok("{\"ok\":true,\"ts\":\"1.2\"}");
            },
            ignored -> {});

    assertEquals("1.2", client.postMessage("C123", "hello").path("ts").asText());
    assertEquals("C123", forms.getFirst().get("channel"));
    assertEquals("hello", forms.getFirst().get("text"));
  }

  @Test
  void classifiesAuthenticationErrorsSeparately() {
    SlackClient client =
        client(
            (uri, form, headers) -> ok("{\"ok\":false,\"error\":\"token_expired\"}"),
            ignored -> {});

    SlackAuthException error = assertThrows(SlackAuthException.class, client::authTest);
    assertEquals("token_expired", error.getCode());
    assertTrue(error.getMessage().contains("slack-notifier login"));
  }

  @Test
  void inactiveAccountRequiresRestoringAccessRatherThanRefreshing() {
    SlackClient client =
        client(
            (uri, form, headers) -> ok("{\"ok\":false,\"error\":\"account_inactive\"}"),
            ignored -> fail("An inactive account must not be retried"));

    SlackAuthException error = assertThrows(SlackAuthException.class, client::authTest);
    assertTrue(error.getMessage().contains("workspace administrator"));
    assertTrue(error.getMessage().contains("restore access"));
    assertFalse(error.getMessage().contains("slack-notifier login"));
  }

  @Test
  void doesNotRetryWritesAfterServerOrNetworkErrors() {
    AtomicInteger calls = new AtomicInteger();
    SlackClient serverFailure =
        client(
            (uri, form, headers) -> {
              calls.incrementAndGet();
              return new SlackHttpResponse(503, Map.of(), "boom");
            },
            ignored -> {});
    IOException httpError =
        assertThrows(IOException.class, () -> serverFailure.postMessage("C123", "hello"));
    assertTrue(httpError.getMessage().contains("HTTP 503"));
    assertEquals(1, calls.get());

    SlackClient networkFailure =
        client(
            (uri, form, headers) -> {
              calls.incrementAndGet();
              throw new IOException("network down");
            },
            ignored -> {});
    IOException networkError =
        assertThrows(IOException.class, () -> networkFailure.postMessage("C123", "hello"));
    assertEquals("network down", networkError.getMessage());
    assertEquals(2, calls.get());
  }

  @Test
  void retriesReadsOnServerErrorsAndWritesWhenRateLimited() throws Exception {
    AtomicInteger readCalls = new AtomicInteger();
    List<Long> readSleeps = new ArrayList<>();
    SlackClient readClient =
        client(
            (uri, form, headers) ->
                readCalls.incrementAndGet() == 1
                    ? new SlackHttpResponse(503, Map.of(), "boom")
                    : ok("{\"ok\":true,\"user\":\"alice\"}"),
            readSleeps::add);

    assertEquals("alice", readClient.authTest().path("user").asText());
    assertEquals(2, readCalls.get());
    assertEquals(1, readSleeps.size());
    assertTrue(readSleeps.getFirst() >= 1_000 && readSleeps.getFirst() < 1_250);

    AtomicInteger writeCalls = new AtomicInteger();
    List<Long> writeSleeps = new ArrayList<>();
    SlackClient rateLimitedClient =
        client(
            (uri, form, headers) ->
                writeCalls.incrementAndGet() == 1
                    ? new SlackHttpResponse(
                        429, Map.of("Retry-After", List.of("1")), "")
                    : ok("{\"ok\":true,\"ts\":\"1.2\"}"),
            writeSleeps::add);
    assertEquals("1.2", rateLimitedClient.postMessage("C123", "hello").path("ts").asText());
    assertEquals(2, writeCalls.get());
    assertEquals(List.of(1_000L), writeSleeps);
  }

  @Test
  void reportsOtherSlackErrorsAsApiErrors() {
    SlackClient client =
        client(
            (uri, form, headers) -> ok("{\"ok\":false,\"error\":\"channel_not_found\"}"),
            ignored -> {});

    SlackApiException error = assertThrows(SlackApiException.class, client::authTest);
    assertEquals("channel_not_found", error.getCode());
  }

  @Test
  void forbiddenResponseReportsSafeMetadataWithoutRetryingOrExposingSecrets() {
    ByteArrayOutputStream log = new ByteArrayOutputStream();
    AtomicInteger calls = new AtomicInteger();
    SlackClient client = new SlackClient("https://acme.slack.com", CREDENTIALS,
        (uri, form, headers) -> {
          calls.incrementAndGet();
          return new SlackHttpResponse(403, Map.of(
              "Content-Type", List.of("text/html; charset=utf-8"),
              "X-Slack-Req-Id", List.of("12345678-abcd"),
              "Set-Cookie", List.of("d=xoxd-secret")),
              "<html>xoxc-secret xoxd-secret</html>");
        }, ignored -> fail("403 must not be retried"),
        new Diagnostics(true, new PrintWriter(log)));

    IOException error = assertThrows(IOException.class, client::authTest);
    assertTrue(error.getMessage().contains("HTTP 403"));
    assertTrue(error.getMessage().contains("--verbose"));
    assertTrue(error.getMessage().contains("VPN/proxy"));
    assertEquals(1, calls.get());
    String output = log.toString();
    assertTrue(output.contains("POST acme.slack.com/api/auth.test"));
    assertTrue(output.contains("HTTP 403; response=HTML; Slack request ID=12345678-abcd"));
    assertFalse(output.contains("xoxc-"));
    assertFalse(output.contains("xoxd-"));
    assertFalse(output.contains(CREDENTIALS.dbd()));
    assertFalse(output.contains(CREDENTIALS.userAgent()));
    assertFalse(output.contains("Set-Cookie"));
    assertFalse(output.contains("<html>"));
  }

  @Test
  void diagnosticsReportRetriesButOmitPayloadsAndUntrustedHeaders() throws Exception {
    ByteArrayOutputStream log = new ByteArrayOutputStream();
    AtomicInteger calls = new AtomicInteger();
    SlackClient client = new SlackClient("https://acme.slack.com", CREDENTIALS,
        (uri, form, headers) -> calls.incrementAndGet() == 1
            ? new SlackHttpResponse(429, Map.of("Retry-After", List.of("1")), "")
            : new SlackHttpResponse(200, Map.of(
                "Content-Type", List.of("application/json"),
                "X-Slack-Req-Id", List.of("xoxc-secret\ninjected")),
                "{\"ok\":true,\"text\":\"private message\"}"),
        ignored -> {}, new Diagnostics(true, new PrintWriter(log)));
    assertTrue(client.postMessage("C123", "private message").path("ok").asBoolean());
    String output = log.toString();
    assertTrue(output.contains("Retrying after 1000ms"));
    assertTrue(output.contains("attempt 2/4"));
    assertTrue(output.contains("response=JSON; Slack request ID=unavailable"));
    assertTrue(output.contains("Slack API result: ok"));
    assertFalse(output.contains("private message"));
    assertFalse(output.contains("C123"));
    assertFalse(output.contains("xoxc-"));
    assertFalse(output.contains("xoxd-"));
    assertFalse(output.contains(CREDENTIALS.dbd()));
    assertFalse(output.contains("injected"));
  }

  @Test
  void diagnosticsAreSilentUnlessEnabled() throws Exception {
    ByteArrayOutputStream log = new ByteArrayOutputStream();
    SlackClient client = new SlackClient("https://acme.slack.com", CREDENTIALS,
        (uri, form, headers) -> ok("{\"ok\":true}"), ignored -> {},
        new Diagnostics(false, new PrintWriter(log)));
    client.authTest();
    assertEquals("", log.toString());
  }

  @Test
  void identifiesDeviceBoundCookieRejectionAndMissingCaptureSupport() {
    ByteArrayOutputStream log = new ByteArrayOutputStream();
    SlackClient client = new SlackClient("https://acme.slack.com", CREDENTIALS,
        (uri, form, headers) -> new SlackHttpResponse(403,
            Map.of("Content-Type", List.of("application/json")),
            "{\"ok\":false,\"error\":\"dbsc_cookie_invalid\",\"detail\":\"xoxd-secret\"}"),
        ignored -> fail("Device-bound cookie rejection must not be retried"),
        new Diagnostics(true, new PrintWriter(log)));
    IOException error = assertThrows(IOException.class, client::authTest);
    assertTrue(error.getMessage().contains("dbsc_cookie_invalid"));
    assertTrue(error.getMessage().contains("slack-notifier login --headless"));
    assertTrue(log.toString().contains("Slack API error: dbsc_cookie_invalid"));
    assertFalse(log.toString().contains("xoxd-secret"));
  }

  @Test
  void omitsUnsafeErrorIdentifiersOnHttpFailures() {
    ByteArrayOutputStream log = new ByteArrayOutputStream();
    SlackClient client = new SlackClient("https://acme.slack.com", CREDENTIALS,
        (uri, form, headers) -> new SlackHttpResponse(403, Map.of(),
            "{\"error\":\"xoxc-secret\\ninjected\"}"),
        ignored -> fail("403 must not be retried"),
        new Diagnostics(true, new PrintWriter(log)));
    IOException error = assertThrows(IOException.class, client::authTest);
    assertFalse(error.getMessage().contains("xoxc-"));
    assertFalse(log.toString().contains("xoxc-"));
    assertFalse(log.toString().contains("injected"));
  }

  @Test
  void supportsWorkspacesWithoutDbdAndRefusesExpiredCookiesBeforeSending() throws Exception {
    StoredCredentials withoutDbd = new StoredCredentials("xoxc-test", "xoxd-test",
        null, null, "TestBrowser/1");
    SlackClient noDbd = new SlackClient("https://acme.slack.com", withoutDbd,
        (uri, form, headers) -> {
          assertEquals("d=xoxd-test", headers.get("Cookie"));
          return ok("{\"ok\":true}");
        }, ignored -> {});
    noDbd.authTest();

    StoredCredentials expired = new StoredCredentials("xoxc-test", "xoxd-test",
        "device-secret", 1L, "TestBrowser/1");
    SlackClient expiredClient = new SlackClient("https://acme.slack.com", expired,
        (uri, form, headers) -> fail("Expired credentials must not be sent"), ignored -> {});
    SlackAuthException error = assertThrows(SlackAuthException.class, expiredClient::authTest);
    assertEquals("dbd_cookie_expired", error.getCode());
    assertTrue(error.getMessage().contains("login --headless"));
    assertFalse(error.getMessage().contains("device-secret"));
  }

  @Test
  void rejectsHeaderInjectionInsteadOfInventingBrowserCredentials() {
    for (String agent : List.of("", " ", "Browser\r\nCookie: stolen", "Browser\u007f",
        "Browser\u00e9", "a".repeat(1025))) {
      assertThrows(IllegalArgumentException.class, () ->
          new StoredCredentials("xoxc-test", "xoxd-test", null, null, agent));
    }
    assertThrows(IllegalArgumentException.class, () ->
        new StoredCredentials("xoxc-test", "xoxd-test", null, null, null));
    for (String cookie : List.of("", "bad;cookie", "bad,cookie", "bad cookie", "bad\r\ncookie",
        "\"quoted\"", "bad\\cookie")) {
      assertThrows(IllegalArgumentException.class, () ->
          new StoredCredentials("xoxc-test", "xoxd-test", cookie, null, "TestBrowser/1"));
    }
  }

  private static SlackClient client(SlackHttpTransport transport, SlackSleeper sleeper) {
    return new SlackClient("https://acme.slack.com/", CREDENTIALS, transport, sleeper);
  }

  private static SlackHttpResponse ok(String body) {
    return new SlackHttpResponse(200, Map.of(), body);
  }
}
