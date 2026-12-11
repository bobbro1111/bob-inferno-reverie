package com.bob.plugins.Inferno.data;

/** One "Extra items" entry from the config: id:amount, optionally id:amount:s to force it stackable. */
public final class ExtraItem {
    private final int id;
    private final int amount;
    private final boolean forcedStackable;

    public ExtraItem(int id, int amount, boolean forcedStackable) {
        this.id = id;
        this.amount = amount;
        this.forcedStackable = forcedStackable;
    }

    public int id() {
        return id;
    }

    public int amount() {
        return amount;
    }

    /** The entry ended in ":s": treat as stackable whatever the item definition says. */
    public boolean forcedStackable() {
        return forcedStackable;
    }
}
