package com.bob.plugins.Inferno.state;

import dev.reverie.api.methods.magic.Ancient;
import dev.reverie.api.methods.magic.Magic;
import dev.reverie.api.methods.magic.Spell;
import dev.reverie.api.methods.magic.Spellbook;

/**
 * Picks the best ice and blood spell the account can cast right now (level, runes, spellbook), so the
 * solver's "Ice Barrage" and "Blood Barrage" degrade to Burst / Blitz / Rush on lower Magic levels.
 * Area spells come first: the nibbler freeze and the healer casts are worth most on a 3x3.
 */
public final class Spells {

    public static final class Choice {
        private final Spell spell;
        private final boolean area;
        private final int freezeTicks;

        public Choice(Spell spell, boolean area, int freezeTicks) {
            this.spell = spell;
            this.area = area;
            this.freezeTicks = freezeTicks;
        }

        public Spell spell() {
            return spell;
        }

        public boolean area() {
            return area;
        }

        public int freezeTicks() {
            return freezeTicks;
        }
    }

    private static final Choice[] ICE = {
            new Choice(Ancient.ICE_BARRAGE, true, 32),
            new Choice(Ancient.ICE_BURST, true, 16),
            new Choice(Ancient.ICE_BLITZ, false, 24),
            new Choice(Ancient.ICE_RUSH, false, 8),
    };
    private static final Choice[] BLOOD = {
            new Choice(Ancient.BLOOD_BARRAGE, true, 0),
            // Blitz before Burst, healing is cast on single leftovers, where Blitz hits harder (25 against 21).
            new Choice(Ancient.BLOOD_BLITZ, false, 0),
            new Choice(Ancient.BLOOD_BURST, true, 0),
            new Choice(Ancient.BLOOD_RUSH, false, 0),
    };

    private Choice ice;
    private Choice blood;
    private boolean ancient;

    /** Re-evaluate once per tick. */
    public void refresh() {
        ice = null;
        blood = null;
        ancient = Magic.getSpellbook() == Spellbook.ANCIENT;
        if (!ancient) {
            return;
        }
        ice = first(ICE);
        blood = first(BLOOD);
    }

    private static Choice first(Choice[] options) {
        for (Choice c : options) {
            if (Magic.canCast(c.spell())) {
                return c;
            }
        }
        return null;
    }

    /** On the Ancient spellbook, as of the last refresh. */
    public boolean ancient() {
        return ancient;
    }

    public Choice ice() {
        return ice;
    }

    public Choice blood() {
        return blood;
    }
}
