package com.jobpilot.source;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Runs one piece of work per company / board, a few at a time, instead of one after another. */
final class Parallel {

    /** Companies a source reads at once: fast, but gentle on each hiring tool. */
    static final int AT_ONCE = 12;

    private Parallel() {
    }

    static <T> void each(List<T> items, Consumer<T> work) {
        each(items, AT_ONCE, work);
    }

    static <T> void each(List<T> items, int atOnce, Consumer<T> work) {
        try (var pool = Executors.newFixedThreadPool(atOnce, Thread.ofVirtual().factory())) {
            for (T item : items) {
                pool.submit(() -> {
                    try {
                        work.accept(item);
                    } catch (RuntimeException e) {
                        org.slf4j.LoggerFactory.getLogger(Parallel.class).debug("{} failed: {}", item, e.getMessage());
                    }
                });
            }
        }
    }
}
