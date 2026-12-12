package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.data.Style;
import dev.reverie.api.Unobfuscated;

/**
 * Everything the solver wants done in the coming tick. It describes the end state (which set is worn,
 * which prayers are up, where to stand, what to hit); {@code ActionDispatcher} turns it into the fewest
 * client actions and enforces the per-tick action cap.
 */
public final class TickPlan {

    public enum Gear {
        @Unobfuscated
        RANGED,
        @Unobfuscated
        MAGE
    }

    public enum Spell {
        @Unobfuscated
        FREEZE,
        @Unobfuscated
        BLOOD
    }

    public enum Bolts {
        @Unobfuscated
        RUBY,
        @Unobfuscated
        DIAMOND
    }

    /** 2 = Rigour / Augury, 1 = Eagle Eye / Mystic Might, 0 = none. */
    public int offensiveTier;
    /** The offensive prayer is for a spell (Augury line) instead of the weapon (Rigour line). */
    public boolean offensiveMagic;

    /** Overhead for the coming tick; null = none needed. */
    public Style overhead;
    public String prayerReason = "idle";
    /**
     * Best guess when no attack is predicted: the style of the most dangerous monster that could hit us.
     * Shown instead of nothing in 1-tick mode, where an overhead costs no prayer.
     */
    public Style fallbackOverhead;

    public Gear gear = Gear.RANGED;
    /** Overlay the tank helmet / body / legs for this tick. */
    public boolean tank;
    /** With the tank overlay: also the one-handed ranged weapon and shield. */
    public boolean tankShield;
    /** Hold the blowpipe instead of the main ranged weapon. */
    public boolean blowpipe;
    public Bolts bolts;

    /** Attack (or cast on) this mob. */
    public SimMob target;
    /** Cast this instead of using the weapon. */
    public Spell spell;
    public boolean special;

    /** Walk here. Mutually exclusive with target: the later call wins. */
    public Tile moveTo;
    /** Stand still and drop the current target (the client would otherwise walk after it). */
    public boolean holdPosition;
    /** null = leave the run toggle alone. */
    public Boolean run;

    public Potion drink;

    /** Tile the solver is heading for (overlay). */
    public Tile goal;
    public String task = "";

    public void attack(SimMob mob) {
        target = mob;
        spell = null;
        moveTo = null;
        holdPosition = false;
    }

    public void cast(Spell kind, SimMob mob) {
        target = mob;
        spell = kind;
        gear = Gear.MAGE;
        blowpipe = false;
        moveTo = null;
        holdPosition = false;
    }

    public void move(Tile tile) {
        moveTo = tile;
        target = null;
        spell = null;
        holdPosition = false;
    }

    public void clearTarget() {
        target = null;
        spell = null;
        if (moveTo == null) {
            holdPosition = true;
        }
    }
}
