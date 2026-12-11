package com.bob.plugins.Inferno.platform;

import dev.reverie.api.methods.container.impl.equipment.Equipment;
import dev.reverie.api.methods.container.impl.equipment.EquipmentSlot;
import dev.reverie.api.wrappers.items.Item;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * An equipment set as item ids per slot. Reverie has no saved-loadout store, so sets are written in the
 * settings as "SLOT:id" entries, comma separated, e.g. "WEAPON:11785,SHIELD:21000,ARROWS:21946".
 * Alternatives for one slot are separated by "|" (WEAPON:12926|28688). "*n" after an id sets how many the
 * bank trip withdraws (ARROWS:21946*500); without it ammunition is withdrawn as a whole stack.
 */
public final class Loadout implements Iterable<GearItem> {
    private final Map<EquipmentSlot, GearItem> items = new EnumMap<>(EquipmentSlot.class);

    public static Loadout parse(String text) {
        Loadout out = new Loadout();
        if (text == null) {
            return out;
        }
        for (String part : text.split(",")) {
            String[] f = part.trim().split(":");
            if (f.length != 2) {
                continue;
            }
            try {
                EquipmentSlot slot = EquipmentSlot.valueOf(f[0].trim().toUpperCase());
                String[] amountSplit = f[1].split("\\*");
                String[] alts = amountSplit[0].split("\\|");
                int[] ids = new int[alts.length];
                for (int i = 0; i < alts.length; i++) {
                    ids[i] = Integer.parseInt(alts[i].trim());
                }
                out.items.put(slot, amountSplit.length > 1
                        ? new GearItem(slot, Integer.parseInt(amountSplit[1].trim()), ids)
                        : new GearItem(slot, ids));
            } catch (IllegalArgumentException ignored) {
                // unknown slot name or not a number: skip the entry
            }
        }
        return out;
    }

    /** What is worn right now, in the settings format. */
    public static String worn() {
        StringBuilder sb = new StringBuilder();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            Item item = Equipment.getItemInSlot(slot);
            if (item != null && item.getId() > 0) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(slot.name()).append(':').append(item.getId());
            }
        }
        return sb.toString();
    }

    public boolean empty() {
        return items.isEmpty();
    }

    public GearItem item(EquipmentSlot slot) {
        return items.get(slot);
    }

    public int idIn(EquipmentSlot slot) {
        GearItem item = items.get(slot);
        return item == null ? -1 : item.ids()[0];
    }

    /** Every piece is worn. */
    public boolean isWorn() {
        for (GearItem item : items.values()) {
            if (!item.wornPresent()) {
                return false;
            }
        }
        return !items.isEmpty();
    }

    public List<GearItem> notWorn() {
        List<GearItem> out = new ArrayList<>();
        for (GearItem item : items.values()) {
            if (!item.wornPresent()) {
                out.add(item);
            }
        }
        return out;
    }

    @Override
    public Iterator<GearItem> iterator() {
        return items.values().iterator();
    }
}
