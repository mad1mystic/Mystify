package com.mystify.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class AppOrderTest {
    private static AppOrder.App app(String label, boolean protectedApp, boolean running,
            boolean slept, long sleptAtMs, long lastUsedMs) {
        return new AppOrder.App(label, "pkg." + label, protectedApp, running, slept,
                sleptAtMs, lastUsedMs);
    }

    private static List<String> labels(List<AppOrder.App> apps) {
        List<String> result = new ArrayList<>();
        for (AppOrder.App app : apps) {
            result.add(app.label);
        }
        return result;
    }

    @Test
    public void usedUnprotectedNewestFirst() {
        List<AppOrder.App> apps = new ArrayList<>();
        apps.add(app("old", false, false, false, 0, 1000));
        apps.add(app("new", false, false, false, 0, 3000));
        apps.add(app("mid", false, false, false, 0, 2000));
        Collections.sort(apps, AppOrder.COMPARATOR);
        assertEquals(Arrays.asList("new", "mid", "old"), labels(apps));
    }

    @Test
    public void protectedAfterUsedAndAlphabetical() {
        List<AppOrder.App> apps = new ArrayList<>();
        apps.add(app("zeta", true, false, false, 0, 999999));
        apps.add(app("used", false, false, false, 0, 5000));
        apps.add(app("alpha", true, false, false, 0, 1));
        Collections.sort(apps, AppOrder.COMPARATOR);
        assertEquals(Arrays.asList("used", "alpha", "zeta"), labels(apps));
    }

    @Test
    public void forceStoppedNewestStopFirst() {
        List<AppOrder.App> apps = new ArrayList<>();
        apps.add(app("oldStop", false, false, true, 1000, 500));
        apps.add(app("newStop", false, false, true, 3000, 2000));
        Collections.sort(apps, AppOrder.COMPARATOR);
        assertEquals(Arrays.asList("newStop", "oldStop"), labels(apps));
    }

    @Test
    public void usedAfterStopLeavesForceStoppedGroup() {
        List<AppOrder.App> apps = new ArrayList<>();
        apps.add(app("stopped", false, false, true, 5000, 1000));
        apps.add(app("usedAgain", false, false, true, 5000, 9000));
        apps.add(app("neverUsed", false, false, false, 0, 0));
        Collections.sort(apps, AppOrder.COMPARATOR);
        assertEquals(Arrays.asList("usedAgain", "stopped", "neverUsed"), labels(apps));
    }

    @Test
    public void otherGroupRunningFirstThenAlphabetical() {
        List<AppOrder.App> apps = new ArrayList<>();
        apps.add(app("idleZ", false, false, false, 0, 0));
        apps.add(app("runningA", false, true, false, 0, 0));
        apps.add(app("idleM", false, false, false, 0, 0));
        Collections.sort(apps, AppOrder.COMPARATOR);
        assertEquals(Arrays.asList("runningA", "idleM", "idleZ"), labels(apps));
    }
}