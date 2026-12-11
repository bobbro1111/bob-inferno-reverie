package com.bob.plugins.Inferno.data;

public enum InfernoMode {
    FULL_AUTO("Full auto"),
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
