package io.github.slacknotifier.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.slacknotifier.Diagnostics;
import io.github.slacknotifier.slack.StoredCredentials;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class Capture {
    private static final ObjectMapper JSON = new ObjectMapper();
    private Capture() {}

    public record Workspace(String url, String name, String id, String userId, String token,
        String dbd, Long dbdExpiresAt) {
        @Override public String toString() { return "Workspace[" + name + ", " + id + "]"; }
    }

    public record Result(String cookie, List<Workspace> workspaces, String userAgent,
        String reason, String message) {
        public boolean ok() { return reason == null; }
        @Override public String toString() { return "Capture.Result[" + (ok() ? "ok" : reason) + "]"; }
    }

    private record PageSession(List<Workspace> workspaces, String userAgent) {}

    @FunctionalInterface public interface Session {
        JsonNode call(String method, Map<String, ?> params, String sessionId) throws Exception;
    }
    @FunctionalInterface public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    public static Result capture(Session session, long timeoutMs, Consumer<String> progress,
        Diagnostics diagnostics)
        throws Exception {
        return capture(session, timeoutMs, 2_000, progress, Thread::sleep, System::currentTimeMillis,
            diagnostics);
    }

    public static Result capture(Session session, long timeoutMs, long pollMs,
        Consumer<String> progress, Sleeper sleeper, LongSupplier clock, Diagnostics diagnostics)
        throws Exception {
        long start = clock.getAsLong();
        long deadline = timeoutMs > Long.MAX_VALUE - start ? Long.MAX_VALUE : start + timeoutMs;
        boolean announced = false;
        while (clock.getAsLong() < deadline) {
            PageSession page = readWorkspaces(session, diagnostics);
            List<Workspace> workspaces = page.workspaces();
            if (!workspaces.isEmpty()) {
                progress.accept("Session detected — reading tokens…");
                if (!StoredCredentials.validUserAgent(page.userAgent())) {
                    return new Result(null, List.of(), null, "no_user_agent",
                        "The Slack page's User-Agent was missing or unsafe. Run login again.");
                }
                JsonNode cookies = readCookies(session, diagnostics);
                String cookie = extractCookie(cookies);
                if (cookie == null) {
                    return new Result(null, List.of(), null, "no_cookie",
                        "Signed-in session found, but the `d` session cookie was not readable.\n" +
                        "   Try again, leaving the Slack tab open until capture finishes.");
                }
                List<Workspace> scoped = new ArrayList<>();
                for (Workspace workspace : workspaces) {
                    Workspace captured = withWorkspaceCookie(workspace, cookies, clock.getAsLong() / 1000);
                    diagnostics.log("Workspace session: dbd cookie "
                        + (captured.dbd() == null ? "absent" : "present")
                        + "; expiry " + (captured.dbdExpiresAt() == null ? "not set" : "recorded")
                        + "; browser User-Agent captured.");
                    scoped.add(captured);
                }
                return new Result(cookie, List.copyOf(scoped), page.userAgent(), null, null);
            }
            if (!announced) {
                progress.accept("Waiting for you to sign in to Slack in the browser…");
                announced = true;
            }
            sleeper.sleep(pollMs);
        }
        return new Result(null, List.of(), null, "timeout",
            "Timed out waiting for a signed-in Slack session.\n" +
            "   Run the command again and sign in, or raise --timeout.");
    }

    private static PageSession readWorkspaces(Session session, Diagnostics diagnostics)
        throws InterruptedException {
        try {
            JsonNode targets = session.call("Target.getTargets", Map.of(), null).path("targetInfos");
            diagnostics.log("Browser targets: " + targets.size() + ".");
            for (JsonNode target : targets) {
                if (!"page".equals(target.path("type").asText()) ||
                    !safeSlackUrl(target.path("url").asText())) continue;
                String targetId = target.path("targetId").asText();
                if (targetId.isEmpty()) continue;
                String id = session.call("Target.attachToTarget",
                    Map.of("targetId", targetId, "flatten", true), null).path("sessionId").asText();
                if (id.isEmpty()) continue;
                try {
                    JsonNode raw = session.call("Runtime.evaluate", Map.of(
                        "expression", "window.localStorage.getItem('localConfig_v2')",
                        "returnByValue", true), id).path("result").path("value");
                    List<Workspace> workspaces = extractWorkspaces(raw);
                    diagnostics.log("Slack local storage: " + workspaces.size() + " usable workspace(s).");
                    if (workspaces.isEmpty()) continue;
                    JsonNode agent = session.call("Runtime.evaluate", Map.of(
                        "expression", "navigator.userAgent", "returnByValue", true), id)
                        .path("result").path("value");
                    return new PageSession(workspaces, agent.isTextual() ? agent.asText() : null);
                } finally {
                    session.call("Target.detachFromTarget", Map.of("sessionId", id), null);
                }
            }
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception error) {
            diagnostics.failure("Reading Slack local storage (page may be navigating)", error);
        }
        return new PageSession(List.of(), null);
    }

    private static JsonNode readCookies(Session session, Diagnostics diagnostics) throws InterruptedException {
        for (String method : List.of("Storage.getCookies", "Network.getCookies")) {
            try {
                JsonNode cookies = session.call(method, Map.of(), null).path("cookies");
                String found = extractCookie(cookies);
                diagnostics.log(method + ": d session cookie " + (found == null ? "absent" : "present") + ".");
                if (found != null) return cookies;
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception error) {
                diagnostics.failure(method, error);
            }
        }
        return null;
    }

    public static String extractCookie(JsonNode cookies) {
        if (cookies == null || !cookies.isArray()) return null;
        for (JsonNode item : cookies) {
            String domain = item.path("domain").asText().toLowerCase(Locale.ROOT);
            if (domain.startsWith(".")) domain = domain.substring(1);
            if (!"d".equals(item.path("name").asText()) || !item.path("value").isTextual()
                || !(domain.equals("slack.com") || domain.endsWith(".slack.com"))
                || !firstPartyCookie(item)) continue;
            String value = item.path("value").asText();
            try {
                value = URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ignored) {
                // Keep the original value if it is not valid percent encoding.
            }
            if (value.startsWith("xoxd-")) return value;
        }
        return null;
    }

    public static Workspace withWorkspaceCookie(Workspace workspace, JsonNode cookies, long nowSeconds)
        throws IOException {
        String host = URI.create(workspace.url()).getHost().toLowerCase(Locale.ROOT);
        String value = null;
        Long expiresAt = null;
        for (JsonNode cookie : cookies) {
            if (!"dbd".equals(cookie.path("name").asText()) || !firstPartyCookie(cookie)) continue;
            String domain = cookie.path("domain").asText().toLowerCase(Locale.ROOT);
            String normalized = domain.startsWith(".") ? domain.substring(1) : domain;
            if (!(normalized.equals("slack.com") || normalized.endsWith(".slack.com"))) continue;
            boolean matches = domain.startsWith(".")
                ? host.equals(domain.substring(1)) || host.endsWith(domain)
                : host.equals(domain);
            String path = cookie.path("path").asText("/");
            if (!matches || !(path.equals("/") || path.equals("/api") || path.equals("/api/"))) continue;
            JsonNode rawValue = cookie.path("value");
            String candidate = rawValue.isTextual() ? rawValue.asText() : null;
            if (!StoredCredentials.validCookieValue(candidate)) {
                throw new IOException("Slack supplied an unsafe dbd cookie. Run login again.");
            }
            if (value != null && !value.equals(candidate)) {
                throw new IOException("Multiple conflicting dbd cookies match the workspace."
                    + " Open Slack in the login browser and try again.");
            }
            value = candidate;
            JsonNode expiry = cookie.path("expires");
            if (!expiry.isMissingNode() && !expiry.isNull()) {
                if (!expiry.isNumber() || !Double.isFinite(expiry.asDouble())
                    || !expiry.canConvertToLong() || expiry.asDouble() < 0 && expiry.asDouble() != -1) {
                    throw new IOException("Slack supplied an invalid dbd cookie expiry.");
                }
                if (expiry.asDouble() >= 0) {
                    long seconds = expiry.asLong();
                    if (seconds <= nowSeconds) {
                        throw new IOException("The browser's dbd cookie has expired."
                            + " Let Slack finish loading, then run slack-notifier login again.");
                    }
                    expiresAt = expiresAt == null ? seconds : Math.min(expiresAt, seconds);
                }
            }
        }
        return new Workspace(workspace.url(), workspace.name(), workspace.id(), workspace.userId(),
            workspace.token(), value, expiresAt);
    }

    private static boolean firstPartyCookie(JsonNode cookie) {
        if (cookie.path("partitionKeyOpaque").asBoolean()) return false;
        JsonNode partition = cookie.path("partitionKey");
        return partition.isMissingNode() || partition.isNull()
            || partition.path("topLevelSite").asText().equals("https://slack.com")
                && !partition.path("hasCrossSiteAncestor").asBoolean();
    }

    public static boolean safeSlackUrl(String value) {
        if (value == null || value.isEmpty()) return false;
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null) {
                return false;
            }

            host = host.toLowerCase(Locale.ROOT);
            return host.equals("slack.com") || host.endsWith(".slack.com");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static boolean safeWorkspaceUrl(String value) {
        if (!safeSlackUrl(value)) return false;
        URI uri = URI.create(value);
        return uri.getPort() == -1 && uri.getRawQuery() == null && uri.getRawFragment() == null
            && (uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))
            && !uri.getHost().equalsIgnoreCase("app.slack.com")
            && !uri.getHost().equalsIgnoreCase("slack.com");
    }

    public static Workspace chooseWorkspace(List<Workspace> workspaces, String wanted) {
        if (workspaces.isEmpty()) return null;
        if (wanted == null || wanted.isEmpty()) return workspaces.getFirst();
        String needle = wanted.toLowerCase(Locale.ROOT);
        return workspaces.stream().filter(workspace ->
            workspace.name().toLowerCase(Locale.ROOT).equals(needle)
                || workspace.id().toLowerCase(Locale.ROOT).equals(needle)
                || workspace.url().toLowerCase(Locale.ROOT).contains(needle))
            .findFirst().orElse(null);
    }

    public static List<Workspace> extractWorkspaces(JsonNode raw) {
        if (raw == null) return List.of();
        if (raw.isTextual()) {
            try {
                raw = JSON.readTree(raw.asText());
            } catch (java.io.IOException e) {
                return List.of();
            }
        }
        if (raw == null || !raw.path("teams").isObject()) return List.of();
        List<Workspace> result = new ArrayList<>();
        raw.path("teams").properties().forEach(entry -> {
            JsonNode team = entry.getValue();
            String token = team.path("token").asText();
            String url = team.hasNonNull("url") ? team.path("url").asText() : team.path("domain").asText();
            if (!token.startsWith("xoxc-") || !safeWorkspaceUrl(url)) return;
            String id = team.path("id").isTextual() ? team.path("id").asText() : entry.getKey();
            String name = team.path("name").isTextual() ? team.path("name").asText() : id;
            String userId = team.path("user_id").isTextual() ? team.path("user_id").asText() : null;
            result.add(new Workspace(url.replaceAll("/+$", ""), name, id, userId, token, null, null));
        });
        return result;
    }
}
