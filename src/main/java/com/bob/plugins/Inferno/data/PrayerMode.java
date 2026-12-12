package com.bob.plugins.Inferno.data;

import dev.reverie.api.Unobfuscated;

public enum PrayerMode {
    /** Prayers are switched off and on again inside every tick, so they never drain. */
    @Unobfuscated
    ONE_TICK("1-tick flick"),
    /** Overhead on only for ticks something attacks; drains normally. */
    @Unobfuscated
    LAZY("Lazy (drains prayer)");

    private final String label;

    PrayerMode(String label) {
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }
}
