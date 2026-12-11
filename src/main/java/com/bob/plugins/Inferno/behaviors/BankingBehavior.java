package com.bob.plugins.Inferno.behaviors;

import com.bob.plugins.Inferno.InfernoConfig;
import com.bob.plugins.Inferno.InfernoHelper;
import com.bob.plugins.Inferno.TaskTracker;
import com.bob.plugins.Inferno.data.ExtraItem;
import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.platform.Coord;
import com.bob.plugins.Inferno.platform.GearItem;
import com.bob.plugins.Inferno.platform.Loadout;
import com.bob.plugins.Inferno.platform.Log;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.container.impl.bank.Bank;
import dev.reverie.api.methods.container.impl.equipment.Equipment;
import dev.reverie.api.methods.interactive.GameObjects;
import dev.reverie.api.methods.walking.impl.Walking;
import dev.reverie.api.wrappers.interactive.GameObject;
import dev.reverie.api.wrappers.items.Item;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Outside the Inferno: wear the ranged loadout (most pieces) and fill the inventory with the mage and tank pieces,
 * the potions and the extra items from the config, at the Mor Ul Rek bank chest.
 *
 * Reverie has no loadout system, so the wanted inventory is a plain list of (id, amount) and each
 * step withdraws or equips one thing.
 */
public class BankingBehavior {
    private static final Log log = Log.get(BankingBehavior.class);
    /** One withdrawal or equip per step, so this is far above what a clean trip needs. */
    private static final int MAX_ATTEMPTS = 90;
    /** Tiles from the chest at which it is clicked instead of walking on. */
    private static final int CHEST_REACH = 6;
    private static final String[] EQUIP_ACTIONS = {"Wield", "Wear", "Equip"};

    /** Returned by {@link #bank()} when the script should stop. */
    public static final int STOP = -1;

    /** One inventory entry the setup calls for. */
    private static final class Want {
        final int[] ids;
        /** 0 = the whole stack. */
        final int amount;
        final boolean stackable;

        Want(int[] ids, int amount, boolean stackable) {
            this.ids = ids;
            this.amount = amount;
            this.stackable = stackable;
        }

        int slots() {
            return stackable || amount <= 0 ? 1 : amount;
        }

        int carried() {
            int total = 0;
            for (int id : ids) {
                total += Inventory.count(id);
            }
            return total;
        }

        boolean fulfilled() {
            return amount <= 0 ? carried() > 0 : carried() >= amount;
        }
    }

    private final InfernoConfig config;
    private int attempts;
    private boolean deposited;
    private boolean warnedNoChest;

    public BankingBehavior(InfernoConfig config) {
        this.config = config;
    }

    public boolean applies() {
        return !InfernoHelper.inInferno() && !config.prayerOnly() && !ready();
    }

    private static Loadout loadout(String text) {
        Loadout set = Loadout.parse(text);
        return set.empty() ? null : set;
    }

    /** Needs a Fire cape in the inventory to unlock the Inferno. */
    private boolean needsFireCape() {
        return config.sacrificeCape() && !InfernoHelper.unlocked();
    }

    /** Stackability from the item definition, so it is known away from the bank too. */
    static boolean isStackable(int id) {
        try {
            return new Item(id, 1).isStackable();
        } catch (RuntimeException e) {
            log.warn("Could not look up whether item {} stacks; add :s to its entry if it does", id);
            return false;
        }
    }

    /** Mage and tank pieces that differ from what the ranged set wears, potions, extras. */
    private List<Want> inventory(Loadout ranged) {
        List<Want> inv = new ArrayList<>();
        Set<Integer> added = new HashSet<>();
        for (String text : new String[] {config.mageLoadout(), config.tankLoadout()}) {
            Loadout set = loadout(text);
            if (set == null) {
                continue;
            }
            for (GearItem item : set) {
                int id = item.ids()[0];
                boolean sameAsRanged = ranged.idIn(item.slot()) == id;
                if (!sameAsRanged && added.add(id)) {
                    inv.add(new Want(item.ids(), item.amount(), item.amount() != 1 || isStackable(id)));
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
                boolean stackable = extra.forcedStackable() || isStackable(extra.id());
                inv.add(new Want(new int[] {extra.id()}, extra.amount(), stackable));
            }
        }
        if (needsFireCape()) {
            inv.add(new Want(new int[] {ItemID.TZHAAR_CAPE_FIRE}, 1, false));
        }
        return inv;
    }

    private static void potion(List<Want> inv, Potion potion, int amount) {
        if (amount > 0) {
            inv.add(new Want(new int[] {potion.fullId()}, amount, false));
        }
    }

    private static int slots(List<Want> inv) {
        int total = 0;
        for (Want w : inv) {
            total += w.slots();
        }
        return total;
    }

    public boolean ready() {
        Loadout ranged = loadout(config.rangedLoadout());
        if (ranged == null || !ranged.isWorn()) {
            return false;
        }
        List<Want> inv = inventory(ranged);
        if (slots(inv) > 28) {
            return false; // does not fit in 28 slots: bank() reports it
        }
        for (Want w : inv) {
            if (!w.fulfilled()) {
                return false;
            }
        }
        return true;
    }

    private static boolean equipCarried(GearItem item) {
        Item carried = Inventory.get(item.ids());
        if (carried == null) {
            return false;
        }
        for (String action : EQUIP_ACTIONS) {
            if (carried.hasAction(action)) {
                return carried.interact(action);
            }
        }
        return carried.interact("Wield");
    }

    private static int inBank(int[] ids) {
        for (int id : ids) {
            if (Bank.contains(id)) {
                return id;
            }
        }
        return -1;
    }

    /** One step of the bank trip. Returns the milliseconds to wait before the next step, or {@link #STOP}. */
    public int bank() {
        Loadout ranged = loadout(config.rangedLoadout());
        if (ranged == null) {
            TaskTracker.set("Set a ranged loadout in the settings");
            return 1200;
        }
        List<Want> inv = inventory(ranged);
        if (slots(inv) > 28) {
            log.warn("The configured inventory needs {} slots. Reduce potions or extra items, or mark stacks with :s", slots(inv));
            TaskTracker.set("Inventory setup needs more than 28 slots");
            return STOP;
        }
        if (attempts > MAX_ATTEMPTS) {
            log.warn("Could not get the Inferno setup out of the bank. Equipment not worn: {}", ranged.notWorn());
            TaskTracker.set("Missing items in the bank");
            return STOP;
        }
        TaskTracker.set("Banking");

        // Wear whatever part of the ranged set is carried.
        List<GearItem> notWorn = ranged.notWorn();
        for (GearItem item : notWorn) {
            if (item.carriedPresent()) {
                if (Bank.isOpen()) {
                    Bank.close();
                    return 600;
                }
                attempts++;
                equipCarried(item);
                return 600;
            }
        }
        if (!Bank.isOpen()) {
            return openBank();
        }
        if (!deposited) {
            Bank.depositAllItems();
            deposited = true;
            return 600;
        }
        attempts++;
        // The ranged set first, a piece at a time; it is worn on the next steps.
        for (GearItem item : notWorn) {
            int id = inBank(item.ids());
            if (id < 0) {
                log.warn("Ranged loadout item {} is neither carried, worn nor in the bank", item);
                TaskTracker.set("Missing items in the bank");
                return STOP;
            }
            Bank.withdraw(id, item.amount() <= 0 ? Bank.count(id) : item.amount());
            return 600;
        }
        for (Want w : inv) {
            if (w.fulfilled()) {
                continue;
            }
            int id = inBank(w.ids);
            if (id < 0) {
                log.warn("Item {} from the inventory setup is not in the bank", w.ids[0]);
                TaskTracker.set("Missing items in the bank");
                return STOP;
            }
            int missing = w.amount <= 0 ? Bank.count(id) : w.amount - w.carried();
            Bank.withdraw(id, Math.max(1, Math.min(missing, Bank.count(id))));
            return 600;
        }
        return 600;
    }

    /** Walk to the Mor Ul Rek bank chest, then "Use" on it. */
    private int openBank() {
        Coord here = Rv.playerWorld();
        if (here == null || here.distanceTo(InfernoHelper.BANK_CHEST) > CHEST_REACH) {
            TaskTracker.set("Walking to the bank");
            Walking.walk(Rv.tile(InfernoHelper.BANK_CHEST));
            return 600;
        }
        GameObject chest = GameObjects.closest(ObjectID.TZHAAR_BANK_CHEST);
        if (chest == null) {
            if (!warnedNoChest) {
                warnedNoChest = true;
                log.warn("At {} but no object {} (TZHAAR_BANK_CHEST) is in view", here, ObjectID.TZHAAR_BANK_CHEST);
            }
            TaskTracker.set("Bank chest not found");
            return 1200;
        }
        TaskTracker.set("Opening the bank");
        chest.interact("Use");
        return 1200;
    }

    /** Call when a run starts, so the next trip to the bank starts clean. */
    public void reset() {
        attempts = 0;
        deposited = false;
    }
}
