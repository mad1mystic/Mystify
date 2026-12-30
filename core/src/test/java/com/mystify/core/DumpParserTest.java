package com.mystify.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

public class DumpParserTest {
    @Test
    public void parseDumpTimeUsesGivenZone() {
        String line = "time=\"2026-01-02 03:04:05\"";
        long utc = DumpParser.parseDumpTime(line, 6, ZoneId.of("UTC"));
        long kolkata = DumpParser.parseDumpTime(line, 6, ZoneId.of("Asia/Kolkata"));
        assertEquals(LocalDateTime.parse("2026-01-02T03:04:05")
                .toEpochSecond(ZoneOffset.UTC) * 1000L, utc);
        assertEquals(LocalDateTime.parse("2026-01-02T03:04:05")
                .atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli(), kolkata);
    }

    @Test
    public void parseDumpTimeDefaultZone() {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
            String line = "time=\"2026-01-02 03:04:05\"";
            long expected = LocalDateTime.parse("2026-01-02T03:04:05")
                    .atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli();
            assertEquals(expected, DumpParser.parseDumpTime(line, 6));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    public void parsesTotalPssByProcessSection() {
        String dump = "Total MEMINFO\n"
                + "Total PSS by process:\n"
                + "  123,456K:com.example.a (pid 100)\n"
                + "  2,345kB:com.example.b (pid 200)\n"
                + "  999K:/system/bin/foo (pid 300)\n"
                + "  42K:com.example.c\n"
                + "\n"
                + "TOTAL PSS: 999,999K\n";
        DumpParser.TotalPssResult result = DumpParser.parseTotalPssByProcess(dump);
        assertEquals(Long.valueOf(123456L), result.byPid.get(100));
        assertEquals(Long.valueOf(2345L), result.byPid.get(200));
        assertEquals(Long.valueOf(999L), result.byPid.get(300));
        assertEquals(Long.valueOf(42L), result.byName.get("com.example.c"));
        assertNull(result.byPid.get(999999));
    }

    @Test
    public void parsesTotalForOldAndNewFormats() {
        assertEquals(Long.valueOf(12345L),
                DumpParser.parseTotalKb("TOTAL PSS: 12,345K"));
        assertEquals(Long.valueOf(6789L),
                DumpParser.parseTotalKb("TOTAL: 6,789kB"));
        assertEquals(Long.valueOf(42L),
                DumpParser.parseTotalKb("TOTAL PSS: 42K\n"));
        // Real `dumpsys meminfo -s <pid>` output has no unit suffix.
        assertEquals(Long.valueOf(28093L), DumpParser.parseTotalKb(
                "           TOTAL PSS:    28093            TOTAL RSS:   165708"
                        + "       TOTAL SWAP PSS:       23\n"));
        assertNull(DumpParser.parseTotalKb("no total here"));
    }

    @Test
    public void mapsPidsToPackagesWithUidAndSharedUidNames() {
        String ps = "UID PID NAME\n"
                + "10000 100 com.example.a\n"
                + "10000 101 com.example.a:remote\n"
                + "10001 200 com.example.b\n"
                + "10002 300 com.example.c\n"
                + "10002 301 com.example.d\n"
                + "10002 302 other.process\n";
        Map<Integer, List<String>> uidToPackages = new HashMap<>();
        uidToPackages.put(10000, Arrays.asList("com.example.a"));
        uidToPackages.put(10001, Arrays.asList("com.example.b"));
        uidToPackages.put(10002, Arrays.asList("com.example.c", "com.example.d"));
        Map<Integer, String> mapped = DumpParser.mapPidsToPackages(
                DumpParser.parsePsUidLines(ps), uidToPackages);
        assertEquals("com.example.a", mapped.get(100));
        assertEquals("com.example.a", mapped.get(101));
        assertEquals("com.example.b", mapped.get(200));
        assertEquals("com.example.c", mapped.get(300));
        assertEquals("com.example.d", mapped.get(301));
        assertEquals(null, mapped.get(302));
    }
}