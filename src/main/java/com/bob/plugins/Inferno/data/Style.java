package com.bob.plugins.Inferno.data;

import dev.reverie.api.Unobfuscated;
import dev.reverie.api.methods.prayer.Prayer;

/** Attack style of a monster, and the overhead that blocks it. */
public enum Style {
    @Unobfuscated
    MAGIC(Prayer.PROTECT_FROM_MAGIC),
    @Unobfuscated
    RANGE(Prayer.PROTECT_FROM_MISSILES),
    @Unobfuscated
    MELEE(Prayer.PROTECT_FROM_MELEE);

    private final Prayer protection;

    Style(Prayer protection) {
        this.protection = protection;
    }

    public Prayer protection() {
        return protection;
    }

    /** The style a blob uses after scanning this overhead (magic <-> range). */
    public Style opposite() {
        return this == MAGIC ? RANGE : MAGIC;
    }
}
