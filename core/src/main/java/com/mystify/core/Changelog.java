package com.mystify.core;

import java.util.Arrays;
import java.util.List;

/** About changelog entries, Android-free so the version/length can be JVM-tested. */
public final class Changelog {
    public static final String VERSION = "2.0.4";
    public static final List<String> ENTRIES = Arrays.asList(
            "2.0.4 - Force-closed apps stay below Protected; faster RAM for newly opened apps; changelog updated.",
            "2.0.3 - New and updated apps appear without restart; last-used order; faster, more complete RAM.");

    private Changelog() {
    }
}