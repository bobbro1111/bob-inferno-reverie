package com.bob.plugins.Inferno;

import java.util.concurrent.atomic.AtomicReference;

/** Current task label shown on the overlay. */
public final class TaskTracker {
    private static final AtomicReference<String> CURRENT = new AtomicReference<>("Idle");

    private TaskTracker() {}

    public static void set(String task) {
        CURRENT.set(task);
    }

    public static String get() {
        return CURRENT.get();
    }
}
