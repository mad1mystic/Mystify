package com.mystify.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class ChangelogTest {
    @Test
    public void firstEntryMatchesVersionAndThereAreExactlyTwo() {
        List<String> entries = Changelog.ENTRIES;
        assertEquals(2, entries.size());
        assertTrue(entries.get(0).startsWith(Changelog.VERSION + " - "));
        assertEquals(Changelog.VERSION,
                entries.get(0).substring(0, Changelog.VERSION.length()));
    }
}