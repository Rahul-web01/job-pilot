package com.jobpilot;

import java.nio.file.Path;

/**
 * The data folder (jobpilot.data-dir, ./data unless set), for the few places that keep small files there and have
 * no Spring settings at hand. Set once at startup, before any bean is made.
 */
public final class DataDir {

    private static volatile Path dir = Path.of("data");

    private DataDir() {
    }

    public static Path get() {
        return dir;
    }

    static void set(Path p) {
        dir = p;
    }
}
