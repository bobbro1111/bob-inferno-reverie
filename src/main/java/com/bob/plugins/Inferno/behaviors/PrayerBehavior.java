package com.bob.plugins.Inferno.behaviors;

import com.bob.plugins.Inferno.data.PrayerMode;
import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.solver.TickPlan;
import com.bob.plugins.Inferno.state.GameState;
import com.bob.plugins.Inferno.platform.Log;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.methods.prayer.Prayer;
import dev.reverie.api.methods.prayer.Prayers;
import dev.reverie.api.methods.widget.WidgetActions;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the solver's overhead and offensive-prayer choice into prayer clicks.
 *
 * 1-tick mode: everything off and the wanted prayers on again inside the same tick, every tick, so
 * nothing drains. Being free, an overhead is also held on ticks with no predicted attack.
 */
public final class PrayerBehavior {

    private static final Set<Prayer> MANAGED = Set.of(
            Prayer.PROTECT_FROM_MAGIC, Prayer.PROTECT_FROM_MISSILES, Prayer.PROTECT_FROM_MELEE,
            Prayer.RIGOUR, Prayer.EAGLE_EYE, Prayer.HAWK_EYE, Prayer.AUGURY, Prayer.MYSTIC_MIGHT, Prayer.MYSTIC_LORE);

    /** What to click this tick and how many client actions it takes. */
    public static final class Ops {
        private final List<Prayer> desired;
        private final List<Prayer> off;
        private final List<Prayer> on;
        private final int cost;

        public Ops(List<Prayer> desired, List<Prayer> off, List<Prayer> on, int cost) {
            this.desired = desired;
            this.off = off;
            this.on = on;
            this.cost = cost;
        }

        public List<Prayer> desired() {
            return desired;
        }

        public List<Prayer> off() {
            return off;
        }

        public List<Prayer> on() {
            return on;
        }

        public int cost() {
            return cost;
        }
    }

    private Style lastOverhead;
    /** 1-tick mode: Rigour / Augury on every tick for their Defence bonus (config). */
    public boolean alwaysOffensive = true;

    public void reset() {
        lastOverhead = null;
    }

    public Style shownOverhead() {
        return lastOverhead;
    }

    private static Prayer ranged(int prayerLevel, int tier) {
        boolean rigour = prayerLevel >= 74 && Prayer.RIGOUR.isUnlocked();
        if (tier >= 2) {
            return rigour ? Prayer.RIGOUR : prayerLevel >= 44 ? Prayer.EAGLE_EYE : prayerLevel >= 26 ? Prayer.HAWK_EYE : null;
        }
        // The half-price tier exists only below Rigour.
        return tier == 1 && rigour && prayerLevel >= 44 ? Prayer.EAGLE_EYE : null;
    }

    private static Prayer magic(int prayerLevel, int tier) {
        boolean augury = prayerLevel >= 77 && Prayer.AUGURY.isUnlocked();
        if (tier >= 2) {
            return augury ? Prayer.AUGURY : prayerLevel >= 45 ? Prayer.MYSTIC_MIGHT : prayerLevel >= 27 ? Prayer.MYSTIC_LORE : null;
        }
        return tier == 1 && augury && prayerLevel >= 45 ? Prayer.MYSTIC_MIGHT : null;
    }

    public Ops plan(TickPlan plan, GameState s, PrayerMode mode, boolean hold) {
        List<Prayer> desired = new ArrayList<>();
        Style overhead = plan.overhead;
        if (overhead == null && mode == PrayerMode.ONE_TICK && hold) {
            // Free in 1-tick mode: show the solver's best guess, else the last overhead, else the wave's opener.
            overhead = plan.fallbackOverhead != null ? plan.fallbackOverhead
                    : lastOverhead != null ? lastOverhead : (s.wave() >= 35 ? Style.MAGIC : Style.RANGE);
        }
        if (overhead != null) {
            lastOverhead = overhead;
            desired.add(overhead.protection());
        }
        if (plan.offensiveTier > 0) {
            Prayer offensive = plan.offensiveMagic ? magic(s.prayerLevel(), plan.offensiveTier) : ranged(s.prayerLevel(), plan.offensiveTier);
            if (offensive != null) {
                desired.add(offensive);
            }
        } else if (alwaysOffensive && mode == PrayerMode.ONE_TICK && hold) {
            // Flicked, Rigour and Augury cost nothing and carry +25% Defence: keep one up whenever something is alive.
            Prayer defensive = plan.gear == TickPlan.Gear.MAGE ? magic(s.prayerLevel(), 2) : ranged(s.prayerLevel(), 2);
            if (defensive == Prayer.RIGOUR || defensive == Prayer.AUGURY) {
                desired.add(defensive);
            } else if (plan.gear == TickPlan.Gear.MAGE && ranged(s.prayerLevel(), 2) == Prayer.RIGOUR) {
                desired.add(Prayer.RIGOUR); // no Augury: Rigour's Defence is the same
            }
        }
        if (s.prayer() <= 0) {
            return new Ops(List.of(), List.of(), List.of(), 0);
        }
        List<Prayer> active = Rv.activePrayers();
        if (mode == PrayerMode.ONE_TICK) {
            return new Ops(desired, List.copyOf(active), desired, active.size() + desired.size());
        }
        List<Prayer> off = new ArrayList<>();
        for (Prayer p : active) {
            if (MANAGED.contains(p) && !desired.contains(p)) {
                off.add(p);
            }
        }
        List<Prayer> on = new ArrayList<>();
        for (Prayer p : desired) {
            if (!active.contains(p)) {
                on.add(p);
            }
        }
        return new Ops(desired, off, on, off.size() + on.size());
    }

    private static final Log log = Log.get(PrayerBehavior.class);
    /** Prayer book interface group (541); each prayer is one component of it. */
    private static final int PRAYER_GROUP = 541;
    private final Map<Prayer, Integer> components = new EnumMap<>(Prayer.class);
    private boolean warnedFallback;

    /**
     * One prayer click. Sent straight through the client's menu action handler (no mouse, and the
     * prayer tab does not have to be open, so the inventory tab stays up for gear and potions). The
     * component's first option toggles the prayer whichever way it is, which is what a flick needs:
     * the client still shows the old state for the second click of the same tick.
     */
    private boolean click(Prayer prayer, boolean turnOn) {
        Integer component = components.get(prayer);
        if (component == null) {
            try {
                int child = prayer.getChildIndex();
                if (child > 0) {
                    component = (PRAYER_GROUP << 16) | child;
                    components.put(prayer, component);
                }
            } catch (RuntimeException e) {
                component = null; // prayer book not loaded yet
            }
        }
        if (component != null && WidgetActions.fire(component, null)) {
            return true;
        }
        if (!warnedFallback) {
            warnedFallback = true;
            log.warn("Prayer {} could not be fired directly (component {}); falling back to Prayers.toggle, which opens the prayer tab",
                    prayer, component);
        }
        return Prayers.toggle(turnOn, prayer);
    }

    public void apply(Ops ops, PrayerMode mode) {
        if (ops.cost() == 0) {
            return;
        }
        if (mode == PrayerMode.ONE_TICK) {
            // Everything that is on goes off, then the wanted prayers go on, inside the same tick.
            for (Prayer p : ops.off()) {
                click(p, false);
            }
            for (Prayer p : ops.desired()) {
                click(p, true);
            }
            return;
        }
        for (Prayer p : ops.off()) {
            click(p, false);
        }
        for (Prayer p : ops.on()) {
            click(p, true);
        }
    }
}
