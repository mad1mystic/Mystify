package com.mystify.core;

import java.util.Comparator;

/**
 * Plain, Android-free row ordering so the sort rules can be JVM-tested.
 *
 * <p>App mirrors the fields of {@code AppListAdapter.Entry} that affect order.
 * The mapping from an Entry to an App lives in MainActivity so this class has
 * no Android dependency.
 */
public final class AppOrder {
    private AppOrder() {
    }

    public static final class App {
        public final String label;
        public final String packageName;
        public final boolean protectedApp;
        public final boolean running;
        public final boolean slept;
        public final long sleptAtMs;
        public final long lastUsedMs;

        public App(String label, String packageName, boolean protectedApp,
                boolean running, boolean slept, long sleptAtMs, long lastUsedMs) {
            this.label = label;
            this.packageName = packageName;
            this.protectedApp = protectedApp;
            this.running = running;
            this.slept = slept;
            this.sleptAtMs = sleptAtMs;
            this.lastUsedMs = lastUsedMs;
        }
    }

    /**
     * Order: 0 = unprotected running apps (most recently used first),
     * 1 = protected/SAFE apps (including ones that happen to be running),
     * 2 = closed (force-stopped), 3 = the rest.
     */
    private static int group(App app) {
        if (app.protectedApp) {
            return 1;
        }
        if (app.running) {
            return 0;
        }
        return app.slept ? 2 : 3;
    }

    public static final Comparator<App> COMPARATOR = new Comparator<App>() {
        @Override
        public int compare(App a, App b) {
            int groupA = group(a);
            int groupB = group(b);
            if (groupA != groupB) {
                return groupA < groupB ? -1 : 1;
            }
            if (groupA == 0 && a.lastUsedMs != b.lastUsedMs) {
                return a.lastUsedMs > b.lastUsedMs ? -1 : 1;
            }
            if (groupA == 2 && a.sleptAtMs != b.sleptAtMs) {
                return a.sleptAtMs > b.sleptAtMs ? -1 : 1;
            }
            return a.label.compareToIgnoreCase(b.label);
        }
    };
}
