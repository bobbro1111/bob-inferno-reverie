package com.bob.plugins.Inferno;

import com.bob.plugins.Inferno.data.BoltChoice;
import com.bob.plugins.Inferno.data.ExtraItem;
import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.platform.GearItem;
import com.bob.plugins.Inferno.platform.Loadout;
import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.container.impl.equipment.EquipmentSlot;
import dev.reverie.api.wrappers.items.Item;
import net.runelite.api.gameval.ItemID;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the settings put into the inventory, and how many of its 28 slots that takes. The bank trip
 * withdraws exactly this list and the settings window counts it, so the two cannot disagree.
 */
public final class InventoryPlan {
    public static final int SLOTS = 28;

    private static final int[] BLOWPIPES = {ItemID.TOXIC_BLOWPIPE_LOADED, ItemID.TOXIC_BLOWPIPE_LOADED_ORNAMENT};
    private static final int[] RUNE_POUCHES = {ItemID.BH_RUNE_POUCH, ItemID.DIVINE_RUNE_POUCH,
            ItemID.BH_RUNE_POUCH_TROUVER, ItemID.DIVINE_RUNE_POUCH_TROUVER};

    /** One inventory entry. */
    public static final class Entry {
        public final int[] ids;
        /** 0 = the whole stack. */
        public final int amount;
        public final boolean stackable;

        Entry(int[] ids, int amount, boolean stackable) {
            this.ids = ids;
            this.amount = amount;
            this.stackable = stackable;
        }

        public int slots() {
            return stackable || amount <= 0 ? 1 : amount;
        }
    }

    private InventoryPlan() {
    }

    /**
     * Everything the inventory holds on the way in: the mage and tank pieces the ranged set does not
     * already wear in that slot, the potions, the raw extra items, the second bolt type, blood runes,
     * the blowpipe and the rune pouch. An item listed more than once keeps its first entry, in that
     * order; a blowpipe or bolt that the ranged set wears takes no slot.
     *
     * @param fireCape a Fire cape is carried in to be sacrificed
     */
    public static List<Entry> of(InfernoConfig config, boolean fireCape) {
        List<Entry> inv = new ArrayList<>();
        Set<Integer> added = new HashSet<>();
        Loadout ranged = Loadout.parse(config.rangedLoadout());
        Set<Integer> worn = new HashSet<>();
        for (GearItem item : ranged) {
            for (int id : item.ids()) {
                worn.add(id);
            }
        }
        for (String text : new String[] {config.mageLoadout(), config.tankLoadout()}) {
            for (GearItem item : Loadout.parse(text)) {
                int id = item.ids()[0];
                boolean sameAsRanged = ranged.idIn(item.slot()) == id;
                if (!sameAsRanged && added.add(id)) {
                    inv.add(new Entry(item.ids(), item.amount(), item.amount() != 1 || isStackable(id)));
                }
            }
        }
        potion(inv, Potion.BREW, config.brews());
        potion(inv, Potion.RESTORE, config.restores());
        potion(inv, Potion.BASTION, config.bastions());
        potion(inv, Potion.RANGING, config.rangingPotions());
        potion(inv, Potion.STAMINA, config.staminas());
        potion(inv, Potion.EXTENDED_STAMINA, config.extendedStaminas());
        for (ExtraItem extra : config.extraItems()) {
            if (added.add(extra.id())) {
                // A stack (bolts, runes) takes one slot whatever the amount.
                inv.add(new Entry(new int[] {extra.id()}, extra.amount(), extra.forcedStackable() || isStackable(extra.id())));
            }
        }
        BoltChoice bolts = config.extraBolts();
        if (bolts != BoltChoice.NONE && config.extraBoltAmount() > 0) {
            stack(inv, added, worn, bolts.itemId(), config.extraBoltAmount());
        }
        if (config.bloodRunes() && config.bloodRuneAmount() > 0) {
            stack(inv, added, worn, ItemID.BLOODRUNE, config.bloodRuneAmount());
        }
        // Any blowpipe or pouch already listed or worn stands for the one the switch asks for.
        if (config.blowpipe() && !any(added, BLOWPIPES) && !any(worn, BLOWPIPES)) {
            added.add(BLOWPIPES[0]);
            inv.add(new Entry(new int[] {BLOWPIPES[0]}, 1, false));
        }
        if (config.runePouch() && !any(added, RUNE_POUCHES)) {
            added.add(RUNE_POUCHES[0]);
            inv.add(new Entry(new int[] {RUNE_POUCHES[0]}, 1, false));
        }
        if (fireCape) {
            inv.add(new Entry(new int[] {ItemID.TZHAAR_CAPE_FIRE}, 1, false));
        }
        return inv;
    }

    public static int slots(List<Entry> inv) {
        int total = 0;
        for (Entry e : inv) {
            total += e.slots();
        }
        return total;
    }

    /**
     * A blowpipe is carried, the ranged set wears a shield and no slot is free: the shield has nowhere
     * to go, so the blowpipe cannot be equipped until a potion has been finished.
     */
    public static boolean blowpipeBlocked(InfernoConfig config, List<Entry> inv) {
        if (slots(inv) < SLOTS || Loadout.parse(config.rangedLoadout()).item(EquipmentSlot.SHIELD) == null) {
            return false;
        }
        for (Entry e : inv) {
            for (int id : e.ids) {
                for (int blowpipe : BLOWPIPES) {
                    if (id == blowpipe) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** A rune pouch of any kind is in the inventory right now. */
    public static boolean runePouchCarried() {
        return Inventory.contains(RUNE_POUCHES);
    }

    private static void potion(List<Entry> inv, Potion potion, int amount) {
        if (amount > 0) {
            inv.add(new Entry(new int[] {potion.fullId()}, amount, false));
        }
    }

    private static void stack(List<Entry> inv, Set<Integer> added, Set<Integer> worn, int id, int amount) {
        if (!worn.contains(id) && added.add(id)) {
            inv.add(new Entry(new int[] {id}, amount, true));
        }
    }

    private static boolean any(Set<Integer> ids, int[] of) {
        for (int id : of) {
            if (ids.contains(id)) {
                return true;
            }
        }
        return false;
    }

    private static final Map<Integer, Boolean> STACKABLE = new ConcurrentHashMap<>();

    /** Stackability from the item definition, so it is known away from the bank too. Looked up once per item. */
    public static boolean isStackable(int id) {
        return STACKABLE.computeIfAbsent(id, key -> {
            try {
                return new Item(key, 1).isStackable();
            } catch (RuntimeException | LinkageError e) {
                return false; // not known here: ":s" on the entry forces it
            }
        });
    }
}
