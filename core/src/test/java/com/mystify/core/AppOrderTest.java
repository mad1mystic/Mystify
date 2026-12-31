package com.mystify.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class AppOrderTest {
    private static AppOrder.App app(String name, boolean prot, boolean running,
            boolean slept, long sleptAt, long used) {
        return new AppOrder.App(name, "p." + name, prot, running, slept, sleptAt, used);
    }

    private static List<String> sorted(AppOrder.App... apps) {
        List<AppOrder.App> list = new ArrayList<>(Arrays.asList(apps));
        Collections.sort(list, AppOrder.COMPARATOR);
        List<String> names = new ArrayList<>();
        for (AppOrder.App a : list) {
            names.add(a.label);
        }
        return names;
    }

    @Test
    public void runningThenProtectedThenClosedThenRest() {
        assertEquals(Arrays.asList("new", "old", "safe", "safeIdle", "closed", "rest"), sorted(
                app("rest", false, false, false, 0, 900),
                app("closed", false, false, true, 50, 800),
                app("safe", true, true, false, 0, 999),
                app("safeIdle", true, false, false, 0, 998),
                app("old", false, true, false, 0, 100),
                app("new", false, true, false, 0, 200)));
    }

    @Test
    public void protectedRunningAppStaysInProtectedSection() {
        assertEquals(Arrays.asList("new", "old", "safe", "closed"), sorted(
                app("closed", false, false, true, 50, 800),
                app("safe", true, true, false, 0, 999),
                app("old", false, true, false, 0, 100),
                app("new", false, true, false, 0, 200)));
    }

    @Test
    public void protectedAppWithNoProcessStaysAboveClosed() {
        assertEquals(Arrays.asList("open", "safe", "justClosed"), sorted(
                app("justClosed", false, false, true, 2000, 1000),
                app("safe", true, false, false, 0, 1),
                app("open", false, true, false, 0, 1)));
    }

    @Test
    public void olderRefreshCannotUndoAClose() {
        assertFalse(RunState.running(true, true, true, 200, 0, 100));
        assertTrue(RunState.running(true, true, true, 100, 0, 200));
    }

    @Test
    public void recentUseGuessCannotUndoAClose() {
        assertFalse(RunState.running(true, false, true, 100, 90, 200));
        assertTrue(RunState.running(true, false, true, 100, 150, 200));
        assertFalse(RunState.running(false, true, false, 0, 0, 200));
    }
}
