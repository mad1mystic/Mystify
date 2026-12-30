package com.mystify.core;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plain parsers for dumpsys output. Android-free so the parsing rules can be
 * JVM-tested with real-shaped fixtures.
 */
public final class DumpParser {
    private DumpParser() {
    }

    private static final Pattern PSS_VALUE =
            Pattern.compile("([0-9][0-9,]*)\\s*([kK][bB]?):?");
    private static final Pattern PID =
            Pattern.compile("(?:\\(pid\\s*(\\d+)\\)|pid[= ](\\d+))");
    // `dumpsys meminfo -s <pid>` prints "TOTAL PSS:   28093  TOTAL RSS: ..."
    // with no K/kB suffix, while older/full dumps print "TOTAL PSS: 12,345K".
    // The suffix must therefore be optional.
    private static final Pattern TOTAL =
            Pattern.compile("(?i)\\bTOTAL(?:\\s+PSS)?:\\s*([0-9][0-9,]*)(?:\\s*([kK][bB]?))?");

    /**
     * Parses a dumpsys timestamp ("yyyy-MM-dd HH:mm:ss") as wall-clock time in
     * {@code zone} and returns real epoch milliseconds. The old implementation
     * treated the local fields as UTC; this does not.
     */
    public static long parseDumpTime(String line, int off) {
        return parseDumpTime(line, off, ZoneId.systemDefault());
    }

    public static long parseDumpTime(String line, int off, ZoneId zone) {
        if (off < 0 || off + 19 > line.length()
                || line.charAt(off + 4) != '-' || line.charAt(off + 7) != '-'
                || line.charAt(off + 10) != ' '
                || line.charAt(off + 13) != ':' || line.charAt(off + 16) != ':') {
            return -1L;
        }
        int year = digits(line, off, 4);
        int month = digits(line, off + 5, 2);
        int day = digits(line, off + 8, 2);
        int hour = digits(line, off + 11, 2);
        int minute = digits(line, off + 14, 2);
        int second = digits(line, off + 17, 2);
        if (year < 0 || month < 1 || month > 12 || day < 1 || day > 31
                || hour < 0 || hour > 23 || minute < 0 || minute > 59
                || second < 0 || second > 59) {
            return -1L;
        }
        try {
            LocalDateTime time = LocalDateTime.of(year, month, day, hour, minute, second);
            return time.atZone(zone).toInstant().toEpochMilli();
        } catch (RuntimeException invalidDate) {
            return -1L;
        }
    }

    private static int digits(String line, int off, int count) {
        int value = 0;
        for (int i = 0; i < count; i++) {
            char c = line.charAt(off + i);
            if (c < '0' || c > '9') {
                return -1;
            }
            value = value * 10 + (c - '0');
        }
        return value;
    }

    /** Result of the "Total PSS by process:" section, keyed by PID and name. */
    public static final class TotalPssResult {
        public final Map<Integer, Long> byPid = new LinkedHashMap<>();
        public final Map<String, Long> byName = new LinkedHashMap<>();
    }

    /**
     * Parses only the "Total PSS by process:" section. Accepts K:/kB: values
     * with thousands separators. Lines without a PID are kept by process name.
     */
    public static TotalPssResult parseTotalPssByProcess(String dump) {
        TotalPssResult result = new TotalPssResult();
        if (dump == null) {
            return result;
        }
        boolean inSection = false;
        boolean seen = false;
        for (String raw : dump.split("\n", -1)) {
            String line = raw.trim();
            if (!inSection) {
                if (line.toLowerCase().contains("total pss by process:")) {
                    inSection = true;
                }
                continue;
            }
            if (line.isEmpty()) {
                if (seen) {
                    break;
                }
                continue;
            }
            if (line.toUpperCase(Locale.US).startsWith("TOTAL")) {
                if (seen) {
                    break;
                }
                continue;
            }
            Matcher value = PSS_VALUE.matcher(line);
            if (!value.find()) {
                if (seen) {
                    break;
                }
                continue;
            }
            Long kb = parseKb(value.group(1), value.group(2));
            if (kb == null) {
                if (seen) {
                    break;
                }
                continue;
            }
            Matcher pid = PID.matcher(line);
            if (pid.find()) {
                String rawPid = pid.group(1) != null ? pid.group(1) : pid.group(2);
                try {
                    result.byPid.put(Integer.valueOf(Integer.parseInt(rawPid)), kb);
                } catch (NumberFormatException ignored) {
                    // Fall through to name matching.
                    String name = processName(line, value.end());
                    if (name != null) {
                        result.byName.put(normalizeProcessName(name), kb);
                    }
                }
            } else {
                String name = processName(line, value.end());
                if (name != null) {
                    result.byName.put(normalizeProcessName(name), kb);
                }
            }
            seen = true;
        }
        return result;
    }

    /**
     * Parses the total from a single-PID dumpsys meminfo dump. Accepts both
     * {@code TOTAL PSS:} (modern) and {@code TOTAL:} (Android 8-10).
     */
    public static Long parseTotalKb(String output) {
        if (output == null) {
            return null;
        }
        Matcher matcher = TOTAL.matcher(output);
        if (matcher.find()) {
            return parseKb(matcher.group(1), matcher.group(2));
        }
        return null;
    }

    private static Long parseKb(String number, String suffix) {
        try {
            long value = Long.parseLong(number.replace(",", ""));
            // K and kB both denote kilobytes in dumpsys output.
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String processName(String line, int valueEnd) {
        String rest = line.substring(valueEnd).trim();
        int paren = rest.indexOf('(');
        if (paren >= 0) {
            rest = rest.substring(0, paren);
        }
        rest = rest.trim();
        if (rest.startsWith(":")) {
            rest = rest.substring(1);
        }
        int space = rest.indexOf(' ');
        if (space >= 0) {
            rest = rest.substring(0, space);
        }
        return rest.isEmpty() ? null : rest;
    }

    static String normalizeProcessName(String name) {
        if (name == null) {
            return "";
        }
        String value = name.trim();
        if (value.startsWith("/")) {
            value = value.substring(1);
        }
        int colon = value.indexOf(':');
        if (colon >= 0) {
            value = value.substring(0, colon);
        }
        return value;
    }

    public static final class PidUid {
        public final int uid;
        public final int pid;
        public final String name;

        PidUid(int uid, int pid, String name) {
            this.uid = uid;
            this.pid = pid;
            this.name = name;
        }
    }

    /** Parses {@code ps -A -o UID,PID,NAME} output, skipping the header. */
    public static List<PidUid> parsePsUidLines(String dump) {
        List<PidUid> result = new ArrayList<>();
        if (dump == null) {
            return result;
        }
        for (String raw : dump.split("\n", -1)) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length < 3) {
                continue;
            }
            int uid;
            int pid;
            try {
                uid = Integer.parseInt(parts[0]);
                pid = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                continue; // header
            }
            result.add(new PidUid(uid, pid, parts[2]));
        }
        return result;
    }

    /**
     * Maps PIDs to packages. A UID shared by several packages is matched by
     * process name; single-package UIDs are direct.
     */
    public static Map<Integer, String> mapPidsToPackages(
            List<PidUid> pids, Map<Integer, List<String>> uidToPackages) {
        Map<Integer, String> result = new HashMap<>();
        if (pids == null || uidToPackages == null) {
            return result;
        }
        for (PidUid pidUid : pids) {
            List<String> packages = uidToPackages.get(pidUid.uid);
            if (packages == null || packages.isEmpty()) {
                continue;
            }
            if (packages.size() == 1) {
                result.put(Integer.valueOf(pidUid.pid), packages.get(0));
                continue;
            }
            String name = normalizeProcessName(pidUid.name);
            String match = null;
            for (String pkg : packages) {
                if (pkg.equals(name)) {
                    match = pkg;
                    break;
                }
            }
            if (match != null) {
                result.put(Integer.valueOf(pidUid.pid), match);
            }
        }
        return result;
    }
}