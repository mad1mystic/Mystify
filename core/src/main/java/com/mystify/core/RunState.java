package com.mystify.core;

/** Decides whether a row counts as running after a refresh (Android-free). */
public final class RunState {
    private RunState() {
    }

    /**
     * @param seen      the refresh reported this app
     * @param fromPs    the report is a live process list, not a recent-use guess
     * @param startedAt wall-clock time the refresh started
     */
    public static boolean running(boolean seen, boolean fromPs, boolean slept,
            long sleptAtMs, long lastUsedMs, long startedAt) {
        if (!seen) {
            return false;
        }
        if (slept && sleptAtMs >= startedAt) {
            return false; // the data is older than the close
        }
        // A guess from recent use must not undo a close.
        return fromPs || !slept || lastUsedMs > sleptAtMs;
    }
}
