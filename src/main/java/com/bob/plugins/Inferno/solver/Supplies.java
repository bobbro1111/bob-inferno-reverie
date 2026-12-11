package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.state.GameState;

/** Potions: what to drink this tick and what is kept back for the end of the run. */
public final class Supplies {

    private static final int RESTORE_AT_PRAYER = 30;
    /** Ranged levels a brew has drained before a restore is worth it for the stats alone. */
    private static final int RESTORE_AT_RANGE_DRAIN = 18;
    /**
     * Magic levels a brew has drained before a restore is worth it for the spells alone. Two brews take
     * about 22 levels, which is Ice burst down to Ice rush and Blood blitz down to Blood rush for most
     * accounts, and a bastion dose hides the same drain on Ranged, so the Ranged rule never fires.
     */
    private static final int RESTORE_AT_MAGIC_DRAIN = 18;
    /** Restore doses that are not spent on Magic: prayer and the last waves come first. */
    public int restoreKeptFromMagic = 6;
    /** Sip a restore for drained Magic at all. */
    public boolean restoreForMagic = true;
    /** Brew doses below which hitpoints run lower and ruby bolts are put away. */
    static final int BREW_RESERVE = 8;
    /** Doses kept on Zuk until its healers are out: following the shield works at a walk, dodging sparks does not. */
    private static final int ZUK_HEALER_STAMINA = 2;
    /** Run energy (hundredths of a percent) at or below which an extended stamina dose wastes nothing. */
    private static final int EXTENDED_STAMINA_BELOW = 6000;

    /** Set by the user's config; null = 72 at low Defence (above the mager's 70 max hit), else 55. */
    public Integer brewAtHpOverride;
    /** Bastion (or ranging) doses kept for waves 68-69, and stamina doses kept for them. */
    public int bastionReserve = 4;
    /** Bastion / ranging doses not drunk before the Zuk wave. */
    public int boostDosesForZuk = 4;
    public int staminaReserve = 4;

    /** Reset every tick; a solver may move it for the tick. */
    int brewAtHp = 55;

    private GameState s;
    private TickPlan plan;
    private BuildProfile build;

    void begin(GameState state, TickPlan tickPlan, BuildProfile profile) {
        s = state;
        plan = tickPlan;
        build = profile;
        brewAtHp = brewAtHpOverride != null ? brewAtHpOverride : (build.lowDefence ? 72 : 55);
    }

    int doses(Potion potion) {
        return s.doses(potion);
    }

    boolean drink(Potion potion) {
        if (plan.drink != null || !s.canDrink() || s.doses(potion) <= 0) {
            return false;
        }
        plan.drink = potion;
        return true;
    }

    /** Points one restore dose gives at this Prayer level. */
    int restoreDose() {
        return (int) Math.floor(s.prayerLevel() * 0.27) + 8;
    }

    /** One potion per 3 ticks, emergencies first. {@code brewLimit} caps the brew threshold for this tick. */
    void drinkPotions(boolean inCombat, int brewLimit) {
        if (!s.canDrink()) {
            return;
        }
        int hp = s.hp();
        int rangeDrain = s.rangedLevel() - s.ranged();
        int brewDoses = doses(Potion.BREW);
        // Short of brews: let hitpoints run a little lower (still above a ranger's 46).
        int usual = Math.min(brewAtHp, brewLimit);
        int brewAt = build.economy && brewDoses < BREW_RESERVE ? Math.min(usual, 50) : usual;
        if (hp <= brewAt) {
            drink(Potion.BREW);
            return;
        }
        boolean lowPrayer = !build.infinitePrayer && s.prayer() <= RESTORE_AT_PRAYER;
        // A sip taken for the stats while prayer is nearly full wastes its prayer half: wait until it fits.
        boolean room = s.prayerLevel() - s.prayer() >= restoreDose();
        boolean statsSip = rangeDrain >= RESTORE_AT_RANGE_DRAIN
                && (!build.prayerBudget || room || rangeDrain >= 2 * RESTORE_AT_RANGE_DRAIN);
        // The spells: only with a mage set to cast them in, and only from the doses that can be spared.
        boolean spellSip = restoreForMagic && s.gear().mage() && s.magicLevel() - s.magic() >= RESTORE_AT_MAGIC_DRAIN
                && doses(Potion.RESTORE) > restoreKeptFromMagic && (!build.prayerBudget || room);
        if (lowPrayer || statsSip || spellSip) {
            drink(Potion.RESTORE);
            return;
        }
        if (!inCombat && topUp(hp, rangeDrain, brewDoses, room)) {
            return;
        }
        if (boostRanged(hp, rangeDrain)) {
            return;
        }
        sipStamina();
    }

    /** Between waves: hitpoints and drained stats are brought back up while nothing is attacking. */
    private boolean topUp(int hp, int rangeDrain, int brewDoses, boolean room) {
        int topUpAt = build.economy ? 60 : 75;
        int topUpAbove = build.economy ? 12 : 8;
        if (hp <= topUpAt && brewDoses > topUpAbove) {
            drink(Potion.BREW);
            return true;
        }
        if (rangeDrain >= 8 && doses(Potion.RESTORE) > 8 && (!build.prayerBudget || room)) {
            drink(Potion.RESTORE);
            return true;
        }
        return false;
    }

    /** A dose takes Ranged to about +13 and decays a level at a time. */
    private boolean boostRanged(int hp, int rangeDrain) {
        int below = build.economy ? 6 : 10;
        if (rangeDrain > 0 || s.ranged() >= s.rangedLevel() + below || hp <= 70) {
            return false;
        }
        // Kept back for the end: the reserve through wave 67, half of it through triple Jad.
        int wave = s.wave();
        int keep = wave >= Arena.WAVE_ZUK ? 0 : wave == Arena.WAVE_TRIPLE_JAD ? bastionReserve / 2 : bastionReserve;
        if (wave < Arena.WAVE_ZUK) {
            keep = Math.max(keep, boostDosesForZuk);
        }
        return (doses(Potion.BASTION) > keep && drink(Potion.BASTION))
                || (doses(Potion.RANGING) > keep && drink(Potion.RANGING));
    }

    /** Stamina: sparingly on the way to Zuk, freely on Zuk, never on top of an active dose unless energy is all but gone. */
    private void sipStamina() {
        int energy = s.runEnergy();
        int normal = doses(Potion.STAMINA);
        int extended = doses(Potion.EXTENDED_STAMINA);
        int doses = normal + extended;
        if (doses == 0) {
            return;
        }
        boolean onZuk = s.wave() >= Arena.WAVE_ZUK;
        // Extended doses first on Zuk; before Zuk they are the ones kept back.
        Potion pick = extended > 0 && (onZuk || normal == 0) ? Potion.EXTENDED_STAMINA : Potion.STAMINA;
        boolean big = pick == Potion.EXTENDED_STAMINA;
        boolean sip;
        if (!build.economy) {
            sip = energy < 2000;
        } else {
            // Zuk: topped up at half (60% for an extended dose), well clear of the shield guard's 20%.
            int low = onZuk ? (big ? EXTENDED_STAMINA_BELOW : 5000) : 1500;
            sip = doses > staminaKept() && (s.staminaActive() ? energy < 300 : energy < low);
        }
        // An extended dose above 60% would waste part of its 40 energy.
        if (sip && (!big || energy <= EXTENDED_STAMINA_BELOW)) {
            drink(pick);
        }
    }

    private int staminaKept() {
        int wave = s.wave();
        if (wave >= Arena.WAVE_ZUK) {
            return zukHealersOut() ? 0 : Math.min(ZUK_HEALER_STAMINA, staminaReserve);
        }
        return wave == Arena.WAVE_TRIPLE_JAD ? Math.max(0, staminaReserve - 1) : staminaReserve;
    }

    private boolean zukHealersOut() {
        GameState.Zuk z = s.zuk();
        return (z != null && z.hp() < Arena.ZUK_HEALER_HP)
                || s.mobs().stream().anyMatch(m -> m.type == InfernoNpc.ZUK_HEALER && m.alive());
    }
}
