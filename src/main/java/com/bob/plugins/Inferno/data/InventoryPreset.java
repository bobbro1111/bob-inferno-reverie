package com.bob.plugins.Inferno.data;

import dev.reverie.api.Unobfuscated;

/** A ready-made set of inventory items, on top of the potions and whatever else is configured. */
public enum InventoryPreset {
    @Unobfuscated
    NONE("None"),
    /** Charged blowpipe, a rune pouch (filled by the player) and 500 blood runes. */
    @Unobfuscated
    SAFE("Safe (optimal)");

    private final String label;

    InventoryPreset(String label) {
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }
}
