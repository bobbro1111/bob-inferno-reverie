package com.bob.plugins.Inferno.behaviors;

import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.data.PrayerMode;
import com.bob.plugins.Inferno.platform.Direct;
import com.bob.plugins.Inferno.platform.GearItem;
import com.bob.plugins.Inferno.platform.Log;
import com.bob.plugins.Inferno.platform.Rv;
import com.bob.plugins.Inferno.solver.SimMob;
import com.bob.plugins.Inferno.solver.TickPlan;
import com.bob.plugins.Inferno.solver.Tile;
import com.bob.plugins.Inferno.state.GameState;
import com.bob.plugins.Inferno.state.GearSets;
import com.bob.plugins.Inferno.state.Spells;
import com.bob.plugins.Inferno.state.StateTracker;
import dev.reverie.api.methods.combat.Combat;
import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.container.impl.equipment.Equipment;
import dev.reverie.api.methods.container.impl.equipment.EquipmentSlot;
import dev.reverie.api.methods.walking.impl.Walking;
import dev.reverie.api.wrappers.items.Item;
import net.runelite.api.gameval.ItemID;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns a {@link TickPlan} into client actions, at most {@link #MAX_ACTIONS} per game tick.
 *
 * When the cap bites, room is kept for the prayers, the potion and the move / attack, and gear takes
 * what is left: weapon first, the rest next tick. An attack waits a tick sooner than fire the wrong
 * weapon. Sending order is prayers, gear, potion, run toggle, move / cast / attack, vial drop.
 *
 * Every call here blocks until the client has taken the action, so this runs on the script thread,
 * never in a listener. Actions go through {@link Direct} (no mouse, about 20 ms each), so a full tick
 * of nine takes about 200 ms; {@link #lastDispatchMillis()} is logged each tick.
 */
public final class ActionDispatcher {

    /** The game accepts 10 actions per tick. */
    public static final int MAX_ACTIONS = 9;
    /** An equip that has not taken effect after this many consecutive ticks is treated as refused. */
    private static final int MAX_EQUIP_FAILURES = 2;
    private static final int EQUIP_BACKOFF_TICKS = 10;
    private static final Log log = Log.get(ActionDispatcher.class);

    private final StateTracker tracker;
    private final PrayerBehavior prayers;

    private Tile lastWalk;
    private int lastWalkTick = -100;
    private int lastAttackIndex = -1;
    private boolean lastWasCast;
    private int actionsLastTick;
    private long lastDispatchMillis;
    /** Longer than this and the last actions of a tick may land in the next one. */
    private static final long SLOW_DISPATCH_MILLIS = 450;
    private int deferredSwaps;
    private final Set<Integer> attemptedLastTick = new HashSet<>();
    private final Map<Integer, Integer> failures = new HashMap<>();
    private final Map<Integer, Integer> blockedUntil = new HashMap<>();

    public ActionDispatcher(StateTracker tracker, PrayerBehavior prayers) {
        this.tracker = tracker;
        this.prayers = prayers;
    }

    public int actionsLastTick() {
        return actionsLastTick;
    }

    /** Wall-clock time the last tick's actions took to send. */
    public long lastDispatchMillis() {
        return lastDispatchMillis;
    }

    /** Gear pieces that did not fit under the cap on the last tick. */
    public int deferredSwaps() {
        return deferredSwaps;
    }

    public void reset() {
        lastWalk = null;
        lastAttackIndex = -1;
        lastWasCast = false;
        attemptedLastTick.clear();
        failures.clear();
        blockedUntil.clear();
    }

    /** Scene not live yet: nothing is sent this tick. */
    public void skip() {
        actionsLastTick = 0;
        lastDispatchMillis = 0;
        deferredSwaps = 0;
    }

    /**
     * Scene not live yet: only the walk click goes out. It costs nothing if it is ignored, and the
     * first one that moves us shows that the scene takes actions.
     */
    public void walkOnly(TickPlan plan, GameState s) {
        long started = System.nanoTime();
        deferredSwaps = 0;
        actionsLastTick = plan.moveTo == null ? 0 : walk(plan.moveTo, s, 0);
        lastDispatchMillis = (System.nanoTime() - started) / 1_000_000;
    }

    public void prayersOnly(TickPlan plan, GameState s, PrayerMode mode) {
        long started = System.nanoTime();
        PrayerBehavior.Ops ops = prayers.plan(plan, s, mode, !s.mobs().isEmpty());
        prayers.apply(ops, mode);
        actionsLastTick = ops.cost();
        lastDispatchMillis = (System.nanoTime() - started) / 1_000_000;
    }

    public void execute(TickPlan plan, GameState s, PrayerMode mode) {
        long started = System.nanoTime();
        try {
            dispatch(plan, s, mode);
        } finally {
            lastDispatchMillis = (System.nanoTime() - started) / 1_000_000;
            if (lastDispatchMillis > SLOW_DISPATCH_MILLIS) {
                log.warn("Tick {}: {} actions took {} ms to send; look for a Direct fallback warning above", s.tick(), actionsLastTick, lastDispatchMillis);
            }
        }
    }

    private void dispatch(TickPlan plan, GameState s, PrayerMode mode) {
        int budget = MAX_ACTIONS;
        PrayerBehavior.Ops prayerOps = prayers.plan(plan, s, mode, !s.mobs().isEmpty());
        budget -= prayerOps.cost();
        boolean drink = plan.drink != null && budget > 0;
        if (drink) {
            budget--;
        }
        Spells.Choice spell = plan.spell == null ? null : (plan.spell == TickPlan.Spell.FREEZE ? tracker.spells().ice() : tracker.spells().blood());
        boolean casting = plan.target != null && plan.spell != null && spell != null && plan.target.npc != null;
        boolean attacking = plan.target != null && plan.spell == null && plan.target.npc != null;
        boolean toggleRun = plan.run != null && plan.run != Walking.isRunEnabled();
        boolean cancel = plan.holdPosition && plan.moveTo == null && plan.target == null && Rv.engaged();
        int reserve = (plan.moveTo != null ? 1 : 0) + (casting ? 2 : 0) + (attacking ? 1 : 0)
                + (attacking && plan.special ? 1 : 0) + (toggleRun ? 1 : 0) + (cancel ? 1 : 0);

        List<GearItem> needed = gearToEquip(plan, s);
        int allowed = Math.max(0, Math.min(needed.size(), budget - reserve));
        deferredSwaps = needed.size() - allowed;
        boolean weaponPending = needed.subList(allowed, needed.size()).stream()
                .anyMatch(item -> item.slot() == EquipmentSlot.WEAPON);

        // Prioritizes prayers first to ensure they aren't dropped
        prayers.apply(prayerOps, mode);
        int used = prayerOps.cost();
        for (GearItem item : needed.subList(0, allowed)) {
            int id = item.id();
            equip(id);
            attemptedLastTick.add(id);
            used++;
        }
        boolean swapped = allowed > 0;

        if (drink && drink(plan.drink)) {
            tracker.drank(s.tick());
            used++;
        }

        if (toggleRun && used < MAX_ACTIONS) {
            Direct.toggleRun();
            used++;
        }

        if (plan.moveTo != null) {
            used += walk(plan.moveTo, s, used);
        } else if (casting && used + 2 <= MAX_ACTIONS) {
            Direct.castOn(spell.spell(), plan.target.npc);
            lastWalk = null; // the cast replaces whatever walk was under way
            if (plan.spell == TickPlan.Spell.FREEZE) {
                tracker.freezeSpellCast(spell.freezeTicks());
            }
            lastAttackIndex = plan.target.index;
            lastWasCast = true;
            used += 2;
        } else if (attacking && !weaponPending) {
            used += attack(plan.target, plan.special, s, used, swapped);
        } else if (cancel && used < MAX_ACTIONS) {
            // Walking to our own tile drops the target without moving
            walkTo(s.player());
            lastAttackIndex = -1;
            lastWalk = null;
            used++;
        }
        // An empty vial keeps the inventory full, and then the off-hand has nowhere to go when the blowpipe comes out
        if (used < MAX_ACTIONS && dropEmptyVial()) {
            used++;
        }
        actionsLastTick = used;
    }

    /** Whatever the plan's set lists that is carried and not worn, weapon first, minus what the game keeps refusing. */
    private List<GearItem> gearToEquip(TickPlan plan, GameState s) {
        List<GearItem> needed = new ArrayList<>();
        Set<Integer> stillNeeded = new HashSet<>();
        for (GearItem item : tracker.gear().desired(plan)) {
            if (item.wornPresent() || !item.carriedPresent()) {
                continue;
            }
            int id = item.id();
            stillNeeded.add(id);
            // Asked for last tick and still not worn: the game refused it. After a few of those it is left alone for a while.
            if (attemptedLastTick.contains(id) && failures.merge(id, 1, Integer::sum) >= MAX_EQUIP_FAILURES) {
                blockedUntil.put(id, s.tick() + EQUIP_BACKOFF_TICKS);
                failures.remove(id);
                log.warn("Equipping item {} failed {} ticks running; not retrying for {} ticks (free slots: {})",
                        id, MAX_EQUIP_FAILURES, EQUIP_BACKOFF_TICKS, Inventory.emptySlotCount());
            }
            if (blockedUntil.getOrDefault(id, -1) <= s.tick()) {
                needed.add(item);
            }
        }
        failures.keySet().retainAll(stillNeeded);
        attemptedLastTick.clear();
        return needed;
    }

    /** Returns the actions used (0 or 1). */
    private int walk(Tile to, GameState s, int used) {
        lastAttackIndex = -1;
        // The same walk is not clicked again while it is under way, except on the Zuk wave, where every tick's click counts.
        boolean sameClick = s.wave() < Arena.WAVE_ZUK && to.equals(lastWalk) && s.tick() - lastWalkTick <= 2 && Rv.moving();
        if (sameClick || used >= MAX_ACTIONS) {
            return 0;
        }
        walkTo(to);
        lastWalk = to;
        lastWalkTick = s.tick();
        return 1;
    }

    /** Returns the actions used (0 to 2). */
    private int attack(SimMob target, boolean special, GameState s, int used, boolean swapped) {
        int sent = 0;
        // only does special once weapon is equipped to avoid incorrect spec
        if (special && used < MAX_ACTIONS && Equipment.contains(GearSets.BLOWPIPES) && !Combat.isSpecialActive()) {
            Combat.toggleSpecialAttack(true);
            log.info("Blowpipe special armed on {} (energy {}, hitpoints {})", target.type.label, s.specialEnergy(), s.hp());
            sent++;
        }
        // Equipping anything drops the current target, and a spell cast does not repeat itself
        boolean alreadyOn = lastAttackIndex == target.index && !lastWasCast && !swapped && Rv.engagedWith(target.npc);
        if (!alreadyOn && used + sent < MAX_ACTIONS) {
            Direct.npc(target.npc, "Attack");
            lastWalk = null; // an attack click can walk us somewhere else, the next move must be sent again
            sent++;
        }
        lastAttackIndex = target.index;
        lastWasCast = false;
        return sent;
    }

    /**
     * Walks to a solver tile. With no-click walking on (set at start-up) the client's walk target is set
     * directly; the tile is the copy of the template tile in the loaded instance.
     */
    private void walkTo(Tile to) {
        dev.reverie.api.methods.map.Tile tile = Rv.instance(tracker.grid().toWorld(to));
        if (!Walking.walkOnScreen(tile)) {
            Walking.walkExact(tile);
        }
    }

    private static final String[] EQUIP_ACTIONS = {"Wield", "Wear", "Equip"};

    /** Clicks the carried item's wear option. */
    private static void equip(int id) {
        Direct.item(id, EQUIP_ACTIONS);
    }

    /** Drops one empty vial per tick. */
    private static boolean dropEmptyVial() {
        Item vial = Inventory.get(ItemID.VIAL_EMPTY);
        if (vial == null) {
            return false;
        }
        Direct.item(ItemID.VIAL_EMPTY, "Drop");
        log.info("Dropped an empty vial ({} left, free slots before: {})", Inventory.count(ItemID.VIAL_EMPTY) - 1, Inventory.emptySlotCount());
        return true;
    }

    /** Lowest dose first, so partly used potions are finished before a new one is opened. */
    private static boolean drink(Potion potion) {
        for (int id : potion.ids()) {
            if (Inventory.contains(id)) {
                Direct.item(id, "Drink");
                return true;
            }
        }
        return false;
    }
}
