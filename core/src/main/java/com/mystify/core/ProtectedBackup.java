package com.mystify.core;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Plain-text backup codec for the protected-app package list. Android-free so
 * the format and validation can be JVM-tested.
 *
 * <p>Format: a version header followed by one package name per line. Comments
 * (#) and blank lines are ignored when reading. Readers reject a future
 * header version instead of silently misinterpreting the file.
 */
public final class ProtectedBackup {
    public static final String HEADER = "MYSTIFY_PROTECTED_APPS_V1";
    private static final String HEADER_PREFIX = "MYSTIFY_PROTECTED_APPS_V";

    private ProtectedBackup() {
    }

    public static final class Parsed {
        public final Set<String> packages;
        public final int invalidLines;

        Parsed(Set<String> packages, int invalidLines) {
            this.packages = Collections.unmodifiableSet(packages);
            this.invalidLines = invalidLines;
        }
    }

    /** Serialises package names in stable sorted order. */
    public static String encode(Collection<String> packages) {
        StringBuilder out = new StringBuilder();
        out.append(HEADER).append('\n');
        if (packages != null) {
            TreeSet<String> sorted = new TreeSet<>();
            for (String pkg : packages) {
                if (isValidPackageName(pkg)) {
                    sorted.add(pkg);
                }
            }
            for (String pkg : sorted) {
                out.append(pkg).append('\n');
            }
        }
        return out.toString();
    }

    /**
     * Parses and validates an entire payload before the caller mutates any
     * preference. Throws IllegalArgumentException for an unsupported future
     * version.
     */
    public static Parsed parse(String text) {
        if (text == null) {
            return new Parsed(new LinkedHashSet<String>(), 0);
        }
        String clean = text;
        if (!clean.isEmpty() && clean.charAt(0) == '\ufeff') {
            clean = clean.substring(1);
        }
        Set<String> packages = new LinkedHashSet<>();
        int invalid = 0;
        boolean firstNonEmpty = true;
        for (String raw : clean.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (firstNonEmpty) {
                firstNonEmpty = false;
                if (line.equals(HEADER)) {
                    continue;
                }
                if (line.startsWith(HEADER_PREFIX)) {
                    throw new IllegalArgumentException("Unsupported backup version");
                }
            }
            if (line.startsWith("#")) {
                continue;
            }
            if (line.startsWith(HEADER_PREFIX)) {
                throw new IllegalArgumentException("Unsupported backup version");
            }
            if (isValidPackageName(line)) {
                packages.add(line);
            } else {
                invalid++;
            }
        }
        return new Parsed(packages, invalid);
    }

    public static boolean isValidPackageName(String name) {
        if (name == null || name.isEmpty() || name.length() > 255) {
            return false;
        }
        boolean segmentStart = true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '.') {
                if (segmentStart) {
                    return false;
                }
                segmentStart = true;
                continue;
            }
            boolean letter = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
            boolean digit = c >= '0' && c <= '9';
            boolean underscore = c == '_';
            if (segmentStart) {
                if (!letter && !underscore) {
                    return false;
                }
                segmentStart = false;
            } else if (!letter && !digit && !underscore) {
                return false;
            }
        }
        return !segmentStart;
    }
}
