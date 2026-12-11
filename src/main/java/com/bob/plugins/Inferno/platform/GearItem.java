package com.bob.plugins.Inferno.platform;

import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.container.impl.equipment.Equipment;
import dev.reverie.api.methods.container.impl.equipment.EquipmentSlot;

/** One piece of a loadout: a slot and the item ids that may fill it (any one of them). */
public final class GearItem {
    private final EquipmentSlot slot;
    private final int[] ids;
    /** How many to take from the bank; 0 = the whole stack (ammunition). */
    private final int amount;

    public GearItem(EquipmentSlot slot, int... ids) {
        this(slot, slot == EquipmentSlot.ARROWS ? 0 : 1, ids);
    }

    public GearItem(EquipmentSlot slot, int amount, int[] ids) {
        this.slot = slot;
        this.ids = ids.clone();
        this.amount = amount;
    }

    public int amount() {
        return amount;
    }

    public EquipmentSlot slot() {
        return slot;
    }

    public int[] ids() {
        return ids.clone();
    }

    /** The id that is carried if any is, else the first listed. */
    public int id() {
        for (int id : ids) {
            if (Inventory.contains(id)) {
                return id;
            }
        }
        return ids[0];
    }

    public boolean wornPresent() {
        return Equipment.contains(ids);
    }

    public boolean carriedPresent() {
        return Inventory.contains(ids);
    }

    @Override
    public String toString() {
        return slot + ":" + ids[0];
    }
}
