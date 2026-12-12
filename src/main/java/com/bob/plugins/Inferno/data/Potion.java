package com.bob.plugins.Inferno.data;

import dev.reverie.api.Unobfuscated;
import net.runelite.api.gameval.ItemID;

/** Potions the solver drinks. Ids are listed lowest dose first, so partly used ones are finished first. */
public enum Potion {
    @Unobfuscated
    BREW("Saradomin brew", ItemID._1DOSEPOTIONOFSARADOMIN, ItemID._2DOSEPOTIONOFSARADOMIN, ItemID._3DOSEPOTIONOFSARADOMIN,
            ItemID._4DOSEPOTIONOFSARADOMIN),
    @Unobfuscated
    RESTORE("Super restore", ItemID._1DOSE2RESTORE, ItemID._2DOSE2RESTORE, ItemID._3DOSE2RESTORE, ItemID._4DOSE2RESTORE),
    @Unobfuscated
    BASTION("Bastion potion", ItemID._1DOSEBASTION, ItemID._2DOSEBASTION, ItemID._3DOSEBASTION, ItemID._4DOSEBASTION),
    @Unobfuscated
    RANGING("Ranging potion", ItemID._1DOSERANGERSPOTION, ItemID._2DOSERANGERSPOTION, ItemID._3DOSERANGERSPOTION,
            ItemID._4DOSERANGERSPOTION),
    @Unobfuscated
    STAMINA("Stamina potion", ItemID._1DOSESTAMINA, ItemID._2DOSESTAMINA, ItemID._3DOSESTAMINA, ItemID._4DOSESTAMINA),
    /** 40 run energy a dose (twice a stamina potion) and a longer effect. Ids given by the server owner. */
    @Unobfuscated
    EXTENDED_STAMINA("Extended stamina potion", 31647, 31644, 31641, 31638);

    private final String label;
    /** ids[i] holds i + 1 doses. */
    private final int[] ids;

    Potion(String label, int... ids) {
        this.label = label;
        this.ids = ids;
    }

    public int[] ids() {
        return ids.clone();
    }

    public int fullId() {
        return ids[ids.length - 1];
    }

    @Override
    public String toString() {
        return label;
    }
}
