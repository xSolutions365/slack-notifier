package io.github.slacknotifier.browser;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.slacknotifier.Diagnostics;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CaptureTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static JsonNode json(String text) throws Exception { return JSON.readTree(text); }

    @Test void extractsValidWorkspacesAndRejectsUnsafeHosts() throws Exception {
        JsonNode input = json("""
            {"teams":{"T1":{"url":"https://team.slack.com/","token":"xoxc-one","name":"Team"},
            "T2":{"url":"https://slack.com.evil.test","token":"xoxc-two"},
            "T3":{"url":"https://team.slack.com","token":"bad"}}}
            """);
        List<Capture.Workspace> result = Capture.extractWorkspaces(input);
        assertEquals(1, result.size());
        assertEquals("https://team.slack.com", result.getFirst().url());
        assertEquals("T1", result.getFirst().id());
        assertFalse(Capture.safeSlackUrl("http://team.slack.com"));
        assertFalse(Capture.safeSlackUrl("https://slack.com.evil.test"));
        assertTrue(Capture.safeSlackUrl("https://org.enterprise.slack.com"));
        assertTrue(Capture.extractWorkspaces(json("\"not json\"")).isEmpty());
    }

    @Test void cookieIsDecodedAndPlusIsPreserved() throws Exception {
        assertEquals("xoxd-abc/def+ghi", Capture.extractCookie(
            json("[{\"name\":\"d\",\"domain\":\".slack.com\",\"value\":\"xoxd-abc%2Fdef+ghi\"}]")));
        assertNull(Capture.extractCookie(json("[{\"name\":\"d\",\"domain\":\".slack.com\",\"value\":\"other\"}]")));
        assertNull(Capture.extractCookie(json("[{\"name\":\"d\",\"domain\":\"evil.example\",\"value\":\"xoxd-foreign\"}]")));
    }

    @Test void choosesWorkspaceByNameIdOrUrl() {
        var first = new Capture.Workspace("https://first.slack.com", "First", "T1", null, "xoxc-one", null, null);
        var second = new Capture.Workspace("https://second.slack.com", "Second", "T2", null, "xoxc-two", null, null);
        var workspaces = List.of(first, second);
        assertSame(first, Capture.chooseWorkspace(workspaces, null));
        assertSame(second, Capture.chooseWorkspace(workspaces, "SECOND"));
        assertSame(second, Capture.chooseWorkspace(workspaces, "t2"));
        assertSame(second, Capture.chooseWorkspace(workspaces, "second.slack.com"));
        assertNull(Capture.chooseWorkspace(workspaces, "missing"));
        assertNull(Capture.chooseWorkspace(List.of(), null));
    }

    @Test void waitsForLoginAndFallsBackToOlderCookieMethod() throws Exception {
        AtomicInteger polls = new AtomicInteger();
        List<String> progress = new ArrayList<>();
        Capture.Session session = (method, params, sessionId) -> switch (method) {
            case "Target.getTargets" -> json("{\"targetInfos\":[{\"type\":\"page\",\"url\":\"https://app.slack.com/client\",\"targetId\":\"target\"}]}");
            case "Target.attachToTarget" -> json("{\"sessionId\":\"session\"}");
            case "Target.detachFromTarget" -> json("{}");
            case "Runtime.evaluate" -> "navigator.userAgent".equals(params.get("expression"))
                ? json("{\"result\":{\"value\":\"TestBrowser/1\"}}")
                : polls.getAndIncrement() == 0 ? json("{\"result\":{\"value\":null}}")
                : json("{\"result\":{\"value\":{\"teams\":{\"T\":{\"url\":\"https://team.slack.com\",\"token\":\"xoxc-test\"}}}}}");
            case "Storage.getCookies" -> throw new IllegalStateException("unsupported");
            case "Network.getCookies" -> json("{\"cookies\":[{\"name\":\"d\",\"domain\":\".slack.com\",\"value\":\"xoxd-test\"},{\"name\":\"dbd\",\"domain\":\".team.slack.com\",\"path\":\"/api\",\"value\":\"device%2Fsecret\",\"expires\":2000}]}");
            default -> throw new AssertionError(method);
        };
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        Capture.Result result = Capture.capture(session, 100, 0, progress::add, ms -> {}, () -> 0,
            new Diagnostics(true, new PrintWriter(log)));
        assertTrue(result.ok());
        assertEquals("xoxd-test", result.cookie());
        assertEquals("TestBrowser/1", result.userAgent());
        assertEquals("device%2Fsecret", result.workspaces().getFirst().dbd());
        assertEquals(2000L, result.workspaces().getFirst().dbdExpiresAt());
        assertEquals(1, result.workspaces().size());
        assertEquals(2, polls.get());
        assertTrue(progress.getFirst().contains("Waiting"));
        assertTrue(log.toString().contains("Storage.getCookies failed (IllegalStateException)"));
        assertTrue(log.toString().contains("Network.getCookies: d session cookie present"));
        assertFalse(log.toString().contains("xoxc-test"));
        assertFalse(log.toString().contains("xoxd-test"));
        assertFalse(log.toString().contains("device%2Fsecret"));
        assertFalse(log.toString().contains("unsupported"));
    }

    @Test void reportsNoCookieAndTimeout() throws Exception {
        Capture.Session noCookie = (method, params, sessionId) -> switch (method) {
            case "Target.getTargets" -> json("{\"targetInfos\":[{\"type\":\"page\",\"url\":\"https://app.slack.com\",\"targetId\":\"a\"}]}");
            case "Target.attachToTarget" -> json("{\"sessionId\":\"b\"}");
            case "Runtime.evaluate" -> "navigator.userAgent".equals(params.get("expression"))
                ? json("{\"result\":{\"value\":\"TestBrowser/1\"}}")
                : json("{\"result\":{\"value\":{\"teams\":{\"T\":{\"url\":\"https://team.slack.com\",\"token\":\"xoxc-test\"}}}}}");
            default -> json("{\"cookies\":[]}");
        };
        assertEquals("no_cookie", Capture.capture(noCookie, 100, 0, ignored -> {}, ms -> {}, () -> 0,
            Diagnostics.NONE).reason());
        AtomicLong clock = new AtomicLong();
        Capture.Session none = (method, params, sessionId) -> json("{\"targetInfos\":[]}");
        assertEquals("timeout", Capture.capture(none, 100, 0, ignored -> {}, ms -> {},
            () -> clock.getAndAdd(40), Diagnostics.NONE).reason());
    }

    @Test void diagnosticsOmitBrowserExceptionDetails() throws Exception {
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        AtomicLong clock = new AtomicLong();
        Capture.Session broken = (method, params, sessionId) -> {
            throw new IllegalStateException("xoxc-secret xoxd-secret https://sso.example/?code=secret");
        };
        assertEquals("timeout", Capture.capture(broken, 100, 0, ignored -> {}, ms -> {},
            () -> clock.getAndAdd(40), new Diagnostics(true, new PrintWriter(log))).reason());
        assertTrue(log.toString().contains("IllegalStateException"));
        assertFalse(log.toString().contains("secret"));
        assertFalse(log.toString().contains("sso.example"));
    }

    @Test void scopesDbdToTheWorkspaceApiAndFirstPartyPartition() throws Exception {
        var workspace = new Capture.Workspace("https://team.slack.com", "Team", "T1", null,
            "xoxc-secret", null, null);
        for (String cookie : List.of(
            "{\"domain\":\"other.slack.com\"}",
            "{\"domain\":\"slack.com.evil.example\"}",
            "{\"domain\":\".com\"}",
            "{\"domain\":\"slack.com\"}",
            "{\"domain\":\".eam.slack.com\"}",
            "{\"domain\":\"team.slack.com\",\"path\":\"/client\"}",
            "{\"domain\":\"team.slack.com\",\"partitionKeyOpaque\":true}",
            "{\"domain\":\"team.slack.com\",\"partitionKey\":{\"topLevelSite\":\"https://evil.example\"}}",
            "{\"domain\":\"team.slack.com\",\"partitionKey\":{\"topLevelSite\":\"https://slack.com\",\"hasCrossSiteAncestor\":true}}",
            "{}")) {
            var node = JSON.readValue(cookie, com.fasterxml.jackson.databind.node.ObjectNode.class);
            node.put("name", "dbd").put("value", "device-secret");
            assertNull(Capture.withWorkspaceCookie(workspace, JSON.createArrayNode().add(node), 100).dbd(),
                cookie);
        }
        JsonNode valid = json("""
            [{"name":"dbd","domain":".SLACK.COM","path":"/","value":"device%2Fopaque","expires":2000},
             {"name":"dbd","domain":"team.slack.com","path":"/api/","value":"device%2Fopaque","expires":1000,
              "partitionKey":{"topLevelSite":"https://slack.com","hasCrossSiteAncestor":false}}]
            """);
        Capture.Workspace captured = Capture.withWorkspaceCookie(workspace, valid, 100);
        assertEquals("device%2Fopaque", captured.dbd());
        assertEquals(1000L, captured.dbdExpiresAt());
        assertFalse(captured.toString().contains("device%2Fopaque"));
        assertFalse(captured.toString().contains("xoxc-secret"));
    }

    @Test void refusesConflictingUnsafeAndExpiredDbdCookies() throws Exception {
        var workspace = new Capture.Workspace("https://team.slack.com", "Team", "T1", null,
            "xoxc-secret", null, null);
        for (String cookies : List.of(
            """
            [{"name":"dbd","domain":".slack.com","value":"first"},
             {"name":"dbd","domain":"team.slack.com","value":"second"}]
            """,
            "[{\"name\":\"dbd\",\"domain\":\"team.slack.com\",\"value\":\"bad;cookie\"}]",
            "[{\"name\":\"dbd\",\"domain\":\"team.slack.com\",\"value\":123}]",
            "[{\"name\":\"dbd\",\"domain\":\"team.slack.com\",\"value\":\"device-secret\",\"expires\":\"tomorrow\"}]",
            "[{\"name\":\"dbd\",\"domain\":\"team.slack.com\",\"value\":\"device-secret\",\"expires\":0}]",
            "[{\"name\":\"dbd\",\"domain\":\"team.slack.com\",\"value\":\"device-secret\",\"expires\":100}]")) {
            var error = assertThrows(java.io.IOException.class,
                () -> Capture.withWorkspaceCookie(workspace, json(cookies), 100));
            assertFalse(error.getMessage().contains("device-secret"));
            assertFalse(error.getMessage().contains("bad;cookie"));
        }
        var sessionCookie = Capture.withWorkspaceCookie(workspace, json(
            "[{\"name\":\"dbd\",\"domain\":\"team.slack.com\",\"value\":\"session-cookie\",\"expires\":-1}]"), 100);
        assertEquals("session-cookie", sessionCookie.dbd());
        assertNull(sessionCookie.dbdExpiresAt());
        assertNull(Capture.withWorkspaceCookie(workspace, json("[]"), 100).dbd());
    }

    @Test void rejectsMissingUserAgentAndDetachesThePage() throws Exception {
        List<String> calls = new ArrayList<>();
        Capture.Session session = (method, params, sessionId) -> {
            calls.add(method);
            return switch (method) {
                case "Target.getTargets" -> json("{\"targetInfos\":[{\"type\":\"page\",\"url\":\"https://app.slack.com/client\",\"targetId\":\"target\"}]}");
                case "Target.attachToTarget" -> json("{\"sessionId\":\"session\"}");
                case "Runtime.evaluate" -> "navigator.userAgent".equals(params.get("expression"))
                    ? json("{\"result\":{\"value\":null}}")
                    : json("{\"result\":{\"value\":{\"teams\":{\"T\":{\"url\":\"https://team.slack.com\",\"token\":\"xoxc-test\"}}}}}");
                case "Target.detachFromTarget" -> json("{}");
                default -> throw new AssertionError(method);
            };
        };
        Capture.Result result = Capture.capture(session, 100, 0, ignored -> {}, ms -> {}, () -> 0,
            Diagnostics.NONE);
        assertEquals("no_user_agent", result.reason());
        assertEquals("Target.detachFromTarget", calls.getLast());
    }
}
