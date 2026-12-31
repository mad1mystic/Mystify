package com.mystify.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class ProtectedBackupTest {
    @Test
    public void roundTripSortsAndDeduplicates() {
        String encoded = ProtectedBackup.encode(
                Arrays.asList("com.b.app", "com.a.app", "com.b.app"));
        assertEquals("MYSTIFY_PROTECTED_APPS_V1\ncom.a.app\ncom.b.app\n", encoded);
        ProtectedBackup.Parsed parsed = ProtectedBackup.parse(encoded);
        assertEquals(new HashSet<>(Arrays.asList("com.a.app", "com.b.app")),
                parsed.packages);
        assertEquals(0, parsed.invalidLines);
    }

    @Test
    public void parsesHeaderlessListWithCommentsAndBlankLines() {
        ProtectedBackup.Parsed parsed = ProtectedBackup.parse(
                "\ufeff# comment\n\ncom.example.one\r\ncom.example.two\n");
        assertEquals(new HashSet<>(Arrays.asList("com.example.one", "com.example.two")),
                parsed.packages);
        assertEquals(0, parsed.invalidLines);
    }

    @Test
    public void parsesHeaderAfterLeadingComment() {
        ProtectedBackup.Parsed parsed = ProtectedBackup.parse(
                "# edited by hand\n\nMYSTIFY_PROTECTED_APPS_V1\ncom.a.app\ncom.b.app\n");
        assertEquals(new HashSet<>(Arrays.asList("com.a.app", "com.b.app")),
                parsed.packages);
        assertEquals(0, parsed.invalidLines);
    }

    @Test
    public void rejectsFutureVersionAfterLeadingComment() {
        try {
            ProtectedBackup.parse("# note\nMYSTIFY_PROTECTED_APPS_V2\ncom.a.app\n");
            fail("expected future version rejection");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    @Test
    public void skipsInvalidLinesButReportsCount() {
        ProtectedBackup.Parsed parsed = ProtectedBackup.parse(
                "MYSTIFY_PROTECTED_APPS_V1\ncom.good.app\nnot a package\ncom..bad\n");
        assertEquals(1, parsed.packages.size());
        assertTrue(parsed.packages.contains("com.good.app"));
        assertEquals(2, parsed.invalidLines);
    }

    @Test
    public void rejectsFutureVersion() {
        try {
            ProtectedBackup.parse("MYSTIFY_PROTECTED_APPS_V2\ncom.a.app\n");
            fail("expected future version rejection");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    @Test
    public void validatesPackageNames() {
        assertTrue(ProtectedBackup.isValidPackageName("com.example.app"));
        assertTrue(ProtectedBackup.isValidPackageName("a._b.c2"));
        assertTrue(ProtectedBackup.isValidPackageName("android"));
        assertFalse(ProtectedBackup.isValidPackageName(""));
        assertFalse(ProtectedBackup.isValidPackageName("com..app"));
        assertFalse(ProtectedBackup.isValidPackageName("com.1app"));
        assertFalse(ProtectedBackup.isValidPackageName("com.app;rm"));
        Set<String> none = new HashSet<>();
        assertEquals(none, ProtectedBackup.parse("").packages);
    }
}
