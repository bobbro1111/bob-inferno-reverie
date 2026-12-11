package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.state.GameState;

/** What the account and its gear change about the plan. Read off the snapshot, so a new loadout needs no solver change. */
public final class BuildProfile {

    /** Prayer never drains (1-tick flicking). */
    public final boolean infinitePrayer;
    public final boolean lowDefence;
    /**
     * The careful plan: leave Zuk's shield for sets, tag set mobs early, walk to Jad's healers, ration
     * supplies. On for every weapon: see the constructor.
     */
    public final boolean lowDps;
    /** Meleers and blobs are frozen before they arrive. */
    public final boolean freeze;
    /** Tile cost per extra attacker with line of sight. */
    public final int isolationWeight;
    /** How much an expected hit weighs in the tile cost. */
    public final double hitWeight;
    public final boolean useBlowpipe;
    /** Long waves: supplies are rationed. */
    public final boolean economy;
    /** Offensive prayers are bought only with points the overheads will not need. */
    public final boolean prayerBudget;
    public final boolean useTank;

    public BuildProfile(GameState s) {
        GameState.Gear gear = s.gear();
        infinitePrayer = s.infinitePrayer();
        lowDefence = s.defenceLevel() < 70;
        // Not decided by the weapon (gear.highDps()): only the careful plan has cleared a run, so the
        // fast plan stays off until the damage of a setup can be measured.
        lowDps = true;
        freeze = (lowDefence || lowDps) && s.canFreeze() && gear.mage();
        isolationWeight = (lowDps ? 35 : 0) + (lowDefence ? 20 : 0);
        hitWeight = lowDefence ? 1.5 : 1;
        useBlowpipe = gear.blowpipe() && lowDps;
        economy = lowDps;
        prayerBudget = !infinitePrayer && economy;
        useTank = gear.tank() && lowDps;
    }
}
