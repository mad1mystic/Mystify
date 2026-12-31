package com.mystify.core;

import java.util.Arrays;
import java.util.List;

/** About changelog entries, Android-free so the version/length can be JVM-tested. */
public final class Changelog {
    public static final String VERSION = "2.0.5";
    public static final List<String> ENTRIES = Arrays.asList(
            "2.0.5 - Protected apps can be backed up and restored; protected apps stay in the SAFE section even while running; RAM and running state stay accurate after force-stop.",
            "2.0.4 - Force-closed apps stay below Protected; faster RAM for newly opened apps; changelog updated.");

    private Changelog() {
    }
}