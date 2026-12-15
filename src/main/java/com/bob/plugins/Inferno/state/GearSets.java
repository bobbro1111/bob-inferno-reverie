package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.platform.GearItem;
import com.bob.plugins.Inferno.platform.Loadout;
import com.bob.plugins.Inferno.platform.Rv;
import com.bob.plugins.Inferno.solver.TickPlan;
import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.container.impl.equipment.Equipment;
import dev.reverie.api.methods.container.impl.equipment.EquipmentSlot;
import dev.reverie.api.wrappers.items.Item;
import net.runelite.api.gameval.ItemID;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The ranged, mage and tank sets, read from the item-id loadouts in the settings.
 * The solver only says which set it wants worn; this class works out which items that means.
 */
public final class GearSets {

    public static final int[] RUBY_BOLTS = {ItemID.XBOWS_CROSSBOW_BOLTS_ADAMANTITE_TIPPED_RUBY_ENCHANTED, ItemID.DRAGON_BOLTS_ENCHANTED_RUBY};
    public static final int[] DIAMOND_BOLTS = {ItemID.XBOWS_CROSSBOW_BOLTS_ADAMANTITE_TIPPED_DIAMOND_ENCHANTED, ItemID.DRAGON_BOLTS_ENCHANTED_DIAMOND};
    /** The charged blowpipe (12924 is the empty one). */
    public static final int[] BLOWPIPES = {ItemID.TOXIC_BLOWPIPE_LOADED, ItemID.TOXIC_BLOWPIPE_LOADED_ORNAMENT};

    /** Order the pieces are listed and put on in: main hand, off hand, quiver, chest, legs, head, neck, cape, hands, feet, ring. */
    private static final EquipmentSlot[] ORDER = {
            EquipmentSlot.WEAPON, EquipmentSlot.SHIELD, EquipmentSlot.ARROWS, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.HAT, EquipmentSlot.AMULET, EquipmentSlot.CAPE, EquipmentSlot.HANDS, EquipmentSlot.FEET, EquipmentSlot.RING,
    };

    private String rangedText;
    private String mageText;
    private String tankText;
    private Loadout ranged;
    private Loadout mage;
    private Loadout tank;

    /** (Re)parse the loadouts when one of them changes in the settings. */
    public void load(String rangedText, String mageText, String tankText) {
        if (ranged != null && Objects.equals(rangedText, this.rangedText) && Objects.equals(mageText, this.mageText)
                && Objects.equals(tankText, this.tankText)) {
            return;
        }
        this.rangedText = rangedText;
        this.mageText = mageText;
        this.tankText = tankText;
        ranged = find(rangedText);
        mage = find(mageText);
        tank = find(tankText);
    }

    private static Loadout find(String text) {
        Loadout set = Loadout.parse(text);
        return set.empty() ? null : set;
    }

    public Loadout ranged() {
        return ranged;
    }

    public Loadout mage() {
        return mage;
    }

    public Loadout tank() {
        return tank;
    }

    private static boolean has(int... ids) {
        return Rv.has(ids);
    }

    /** Item id of the ranged loadout's off-hand (any shield or defender works: nothing is keyed on its id), or -1. */
    public int rangedOffhand() {
        return ranged == null ? -1 : ranged.idIn(EquipmentSlot.SHIELD);
    }

    /** Item id of the ranged loadout's weapon, or -1. */
    public int rangedWeapon() {
        return mainWeapon();
    }

    private int mainWeapon() {
        return ranged == null ? -1 : ranged.idIn(EquipmentSlot.WEAPON);
    }

    /** Attack range of the main ranged weapon on its rapid / accurate style. */
    public static int reachOf(int weaponId, int fallback) {
        if (weaponId == ItemID.TWISTED_BOW || isBowfa(weaponId)) {
            return 10;
        }
        if (weaponId == ItemID.XBOWS_CROSSBOW_RUNITE || weaponId == ItemID.XBOWS_CROSSBOW_DRAGON) {
            return 7;
        }
        if (weaponId == ItemID.ACB || weaponId == ItemID.ZARYTE_XBOW) {
            return 8;
        }
        if (isBlowpipe(weaponId)) {
            return 5;
        }
        return fallback;
    }

    public static boolean isBlowpipe(int id) {
        return id == BLOWPIPES[0] || id == BLOWPIPES[1];
    }

    /** Ticks between shots on rapid: the bow of Faerdhinen 4; crossbows and the twisted bow 5. */
    private static final int BOWFA_SPEED = 4;
    private static final int RAPID_SPEED = 5;
    private static final int BLOWPIPE_SPEED = 2;

    public static boolean isBowfa(int id) {
        return id == ItemID.BOW_OF_FAERDHINEN || id == ItemID.BOW_OF_FAERDHINEN_INFINITE
                || id == ItemID.BOW_OF_FAERDHINEN_INFINITE_ITHELL || id == ItemID.BOW_OF_FAERDHINEN_INFINITE_IORWERTH
                || id == ItemID.BOW_OF_FAERDHINEN_INFINITE_TRAHAEARN || id == ItemID.BOW_OF_FAERDHINEN_INFINITE_CADARN
                || id == ItemID.BOW_OF_FAERDHINEN_INFINITE_CRWYS || id == ItemID.BOW_OF_FAERDHINEN_INFINITE_MEILYR
                || id == ItemID.BOW_OF_FAERDHINEN_INFINITE_AMLODD;
    }

    /** Ticks between attacks with this weapon on rapid (used by the attack timer, which Reverie does not provide). */
    public static int speedOf(int weaponId) {
        if (isBlowpipe(weaponId)) {
            return BLOWPIPE_SPEED;
        }
        return isBowfa(weaponId) ? BOWFA_SPEED : RAPID_SPEED;
    }

    /**
     * A two-handed weapon pushes the offhand into the inventory, which needs a free slot. With a shield
     * worn and no slot free the game refuses the swap, so the blowpipe is not offered to the solver at
     * all and it plans around the main weapon's reach instead.
     */
    public static boolean twoHanderFits() {
        if (Equipment.contains(BLOWPIPES)) {
            return true; // already in hand: the shield is in the inventory
        }
        return Equipment.getItemInSlot(EquipmentSlot.SHIELD) == null || Inventory.emptySlotCount() >= 1;
    }

    public GameState.Gear info(int fallbackReach) {
        int weapon = mainWeapon();
        boolean highDps = weapon == ItemID.TWISTED_BOW || isBowfa(weapon);
        boolean blowpipe = !isBlowpipe(weapon) && has(BLOWPIPES) && twoHanderFits();
        boolean shield = ranged != null && ranged.item(EquipmentSlot.SHIELD) != null;
        boolean bolts = isCrossbow(weapon) && has(RUBY_BOLTS) && has(DIAMOND_BOLTS);
        return new GameState.Gear(reachOf(weapon, fallbackReach), blowpipe, mage != null && !mage.empty(),
                tank != null && !tank.empty(), shield, bolts, highDps, isBowfa(weapon) ? BOWFA_SPEED : RAPID_SPEED);
    }

    private static boolean isCrossbow(int weapon) {
        return weapon == ItemID.XBOWS_CROSSBOW_RUNITE || weapon == ItemID.XBOWS_CROSSBOW_DRAGON
                || weapon == ItemID.ACB || weapon == ItemID.ZARYTE_XBOW;
    }

    /** The crossbow's quiver is empty: it cannot fire, whatever is ordered. */
    private boolean quiverEmpty() {
        return isCrossbow(mainWeapon()) && Equipment.getItemInSlot(EquipmentSlot.ARROWS) == null;
    }

    /** The bolts to put into an empty quiver, or null when none of either kind are carried. */
    private static int[] boltsLeft() {
        return Inventory.contains(RUBY_BOLTS) ? RUBY_BOLTS : Inventory.contains(DIAMOND_BOLTS) ? DIAMOND_BOLTS : null;
    }

    /** The crossbow has nothing to fire and nothing carried to load it with. */
    public boolean outOfAmmunition() {
        return quiverEmpty() && boltsLeft() == null;
    }

    /** Ruby bolts carried, quiver included. */
    public static int rubyBolts() {
        return amountOf(RUBY_BOLTS);
    }

    /** Diamond bolts carried, quiver included. */
    public static int diamondBolts() {
        return amountOf(DIAMOND_BOLTS);
    }

    /** What the quiver holds, as "id x amount", or "empty". */
    public static String quiver() {
        Item ammo = Equipment.getItemInSlot(EquipmentSlot.ARROWS);
        return ammo == null ? "empty" : ammo.getId() + " x " + ammo.getAmount();
    }

    private static int amountOf(int[] ids) {
        int total = 0;
        for (int id : ids) {
            Item carried = Inventory.get(id);
            if (carried != null) {
                total += carried.getAmount();
            }
        }
        Item ammo = Equipment.getItemInSlot(EquipmentSlot.ARROWS);
        if (ammo != null) {
            for (int id : ids) {
                if (ammo.getId() == id) {
                    total += ammo.getAmount();
                }
            }
        }
        return total;
    }

    private static GearItem single(EquipmentSlot slot, int... ids) {
        return new GearItem(slot, ids);
    }

    /**
     * What should be worn at the end of the coming tick, weapon first. Only slots the plan cares about
     * are listed; the dispatcher equips whatever is listed, carried, and not already worn.
     */
    public List<GearItem> desired(TickPlan plan) {
        Map<EquipmentSlot, GearItem> want = new EnumMap<>(EquipmentSlot.class);
        Loadout base = plan.gear == TickPlan.Gear.MAGE && mage != null ? mage : ranged;
        boolean swapsBolts = ranged != null && has(RUBY_BOLTS) && has(DIAMOND_BOLTS);
        if (base != null) {
            for (GearItem item : base) {
                EquipmentSlot slot = item.slot();
                // With both bolt types carried the quiver is the solver's business, not the loadout's.
                if (slot != null && !(slot == EquipmentSlot.ARROWS && swapsBolts)) {
                    want.put(slot, item);
                }
            }
        }
        if (plan.tank && tank != null) {
            for (GearItem item : tank) {
                EquipmentSlot slot = item.slot();
                if (slot != null && slot != EquipmentSlot.WEAPON && slot != EquipmentSlot.SHIELD && slot != EquipmentSlot.ARROWS) {
                    want.put(slot, item);
                }
            }
            if (plan.tankShield && ranged != null) {
                if (ranged.item(EquipmentSlot.WEAPON) != null) {
                    want.put(EquipmentSlot.WEAPON, ranged.item(EquipmentSlot.WEAPON));
                }
                if (ranged.item(EquipmentSlot.SHIELD) != null) {
                    want.put(EquipmentSlot.SHIELD, ranged.item(EquipmentSlot.SHIELD));
                }
            }
        }
        if (plan.blowpipe && plan.gear == TickPlan.Gear.RANGED && !plan.tankShield && twoHanderFits()) {
            want.put(EquipmentSlot.WEAPON, single(EquipmentSlot.WEAPON, BLOWPIPES));
            want.remove(EquipmentSlot.SHIELD); // two-handed
        }
        if (plan.bolts != null && !plan.blowpipe) {
            want.put(EquipmentSlot.ARROWS, single(EquipmentSlot.ARROWS, plan.bolts == TickPlan.Bolts.RUBY ? RUBY_BOLTS : DIAMOND_BOLTS));
        }
        // The stack in the quiver has run out. With one kind gone the bolt swap is off and the loadout
        // may name the kind that is gone, so whichever bolts are left go in: an empty crossbow never fires.
        if (plan.gear == TickPlan.Gear.RANGED && quiverEmpty() && boltsLeft() != null) {
            want.put(EquipmentSlot.ARROWS, single(EquipmentSlot.ARROWS, boltsLeft()));
        }
        List<GearItem> out = new ArrayList<>();
        for (EquipmentSlot slot : ORDER) {
            GearItem item = want.get(slot);
            if (item != null) {
                out.add(item);
            }
        }
        return out;
    }
}
