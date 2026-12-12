package com.bob.plugins.Inferno.data;

import dev.reverie.api.Unobfuscated;

public enum InfernoMode {
    @Unobfuscated
    FULL_AUTO("Full auto"),
    @Unobfuscated
    PRAYER_ONLY("Prayer only");

    private final String label;

    InfernoMode(String label) {
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }
}
