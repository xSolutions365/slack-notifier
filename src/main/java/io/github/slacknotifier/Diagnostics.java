package io.github.slacknotifier;

import java.io.PrintWriter;
import java.util.concurrent.TimeUnit;

/** Opt-in metadata only: callers must never pass credentials, payloads or raw exceptions. */
public final class Diagnostics {
    public static final Diagnostics NONE = new Diagnostics(false, new PrintWriter(System.err, true));
    private final boolean enabled;
    private final PrintWriter output;
    private final long start = System.nanoTime();

    public Diagnostics(boolean enabled, PrintWriter output) {
        this.enabled = enabled;
        this.output = output;
    }

    public void log(String metadata) {
        if (enabled) {
            output.println("[verbose +" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                + "ms] " + metadata);
            output.flush();
        }
    }

    public void failure(String stage, Exception error) {
        log(stage + " failed (" + error.getClass().getSimpleName() + "); details omitted for privacy.");
    }
}
