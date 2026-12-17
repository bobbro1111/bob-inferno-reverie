package com.bob.plugins.Inferno.data;

import dev.reverie.api.Unobfuscated;
import net.runelite.api.gameval.ItemID;

/** The second bolt type to carry in the inventory, next to the one in the ranged loadout's quiver. */
public enum BoltChoice {
    @Unobfuscated
    NONE("None", -1),
    @Unobfuscated
    RUBY_DRAGON("Ruby dragon bolts (e)", ItemID.DRAGON_BOLTS_ENCHANTED_RUBY),
    @Unobfuscated
    DIAMOND_DRAGON("Diamond dragon bolts (e)", ItemID.DRAGON_BOLTS_ENCHANTED_DIAMOND),
    @Unobfuscated
    RUBY("Ruby bolts (e)", ItemID.XBOWS_CROSSBOW_BOLTS_ADAMANTITE_TIPPED_RUBY_ENCHANTED),
    @Unobfuscated
    DIAMOND("Diamond bolts (e)", ItemID.XBOWS_CROSSBOW_BOLTS_ADAMANTITE_TIPPED_DIAMOND_ENCHANTED);

    private final String label;
    private final int itemId;

    BoltChoice(String label, int itemId) {
        this.label = label;
        this.itemId = itemId;
    }

    /** -1 for {@link #NONE}. */
    public int itemId() {
        return itemId;
    }

    @Override
    public String toString() {
        return label;
    }
}
