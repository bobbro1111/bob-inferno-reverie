package com.bob.plugins.Inferno.data;

import dev.reverie.api.methods.prayer.Prayer;

/** Attack style of a monster, and the overhead that blocks it. */
public enum Style {
    MAGIC(Prayer.PROTECT_FROM_MAGIC),
    RANGE(Prayer.PROTECT_FROM_MISSILES),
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
