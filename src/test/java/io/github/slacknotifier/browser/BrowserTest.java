package io.github.slacknotifier.browser;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.slacknotifier.Diagnostics;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class BrowserTest {
    @Test void letsAcknowledgedCloseFlushTheProfileWithoutSignals() throws Exception {
        FakeProcess process = new FakeProcess(true);
        Browser.stopGracefully(process, (method, params, id) -> {
            process.events.add(method);
            return new ObjectMapper().createObjectNode();
        }, Diagnostics.NONE);
        assertEquals(List.of("Browser.close", "wait"), process.events);
    }

    @Test void terminatesWhenAcknowledgedCloseDoesNotExit() throws Exception {
        FakeProcess process = new FakeProcess(false);
        Browser.stopGracefully(process, (method, params, id) -> {
            process.events.add(method);
            return new ObjectMapper().createObjectNode();
        }, Diagnostics.NONE);
        assertEquals(List.of("Browser.close", "wait", "destroy", "wait"), process.events);
    }

    @Test void terminatesWhenTheBrowserDoesNotAcknowledgeClose() throws Exception {
        FakeProcess process = new FakeProcess(false);
        Browser.stopGracefully(process, (method, params, id) -> {
            process.events.add(method);
            throw new IllegalStateException("Disconnected");
        }, Diagnostics.NONE);
        assertEquals(List.of("Browser.close", "destroy", "wait"), process.events);
    }

    private static final class FakeProcess extends Process {
        final List<String> events = new ArrayList<>();
        final boolean exitsDuringGrace;
        boolean alive = true;

        FakeProcess(boolean exitsDuringGrace) {
            this.exitsDuringGrace = exitsDuringGrace;
        }

        @Override public boolean waitFor(long timeout, TimeUnit unit) {
            assertEquals(5, unit.toSeconds(timeout));
            events.add("wait");
            if (exitsDuringGrace) alive = false;
            return !alive;
        }

        @Override public void destroy() { events.add("destroy"); alive = false; }
        @Override public boolean isAlive() { return alive; }
        @Override public int waitFor() { alive = false; return 0; }
        @Override public int exitValue() {
            if (alive) throw new IllegalThreadStateException();
            return 0;
        }
        @Override public InputStream getInputStream() { return InputStream.nullInputStream(); }
        @Override public InputStream getErrorStream() { return InputStream.nullInputStream(); }
        @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
    }
}
