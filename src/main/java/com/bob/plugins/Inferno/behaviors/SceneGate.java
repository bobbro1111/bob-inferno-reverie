package com.bob.plugins.Inferno.behaviors;

import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.solver.SimMob;
import com.bob.plugins.Inferno.solver.Tile;
import com.bob.plugins.Inferno.state.GameState;
import dev.reverie.api.Unobfuscated;

/**
 * Holds actions back while the scene does not take them yet. Probably a better way to do this, but I'm not too familiar with rev api.
 *
 * There are two such stretches. For about 11 ticks after the jump in, everything sent is dropped: the
 * walk, the gear, and a potion sip that is then sent again and again. At the start of the Zuk wave
 * everything sent while Zuk is rising (about 8 ticks) is dropped, and a prayer sent then goes through
 * the slow fallback.
 *
 * The solver keeps running and the trace keeps logging; only the sending waits.
 */
public final class SceneGate {

    public enum Hold {
        /** Send the plan. */
        @Unobfuscated
        NONE,
        /** Send the walk click only: it is free, and the first one that moves us ends the wait. */
        @Unobfuscated
        WALK_ONLY,
        /** Send nothing. */
        @Unobfuscated
        ALL
    }

    /** TzKal-Zuk rising out of the lava (AnimationID.ZUK_SPAWN). Nothing we send is taken until it has finished. */
    public static final int ZUK_RISING_ANIMATION = 7563;
    /** The wait normally ends after about 11 ticks. Past this it ends whatever the scene looks like. */
    private static final int ENTRY_MAX_TICKS = 20;
    /** The same for Zuk's rise, which normally takes about 8 ticks. */
    private static final int ZUK_MAX_TICKS = 14;
    /** Actions are taken again from the second tick without the animation. */
    private static final int ZUK_QUIET_TICKS = 2;

    private boolean entryArmed;
    private Tile entryTile;
    private int entryTicks;

    private boolean zukSeen;
    private boolean zukArmed;
    private int zukTicks;
    private int zukQuiet;

    public void reset() {
        entryArmed = false;
        entryTile = null;
        entryTicks = 0;
        zukSeen = false;
        zukArmed = false;
        zukTicks = 0;
        zukQuiet = 0;
    }

    /** We were outside the Inferno on the last tick and are inside on this one. */
    public void entered() {
        reset();
        entryArmed = true;
    }

    /**
     * Once per tick, after the snapshot. {@code zukAnimation} is Zuk's current animation, -1 for none
     * or when Zuk is not there.
     */
    public Hold update(GameState s, int zukAnimation) {
        if (entryArmed) {
            if (entryTile == null) {
                entryTile = s.player();
            }
            entryTicks++;
            boolean fighting = false;
            for (SimMob m : s.mobs()) {
                fighting = fighting || (m.alive() && m.onPlayer);
            }
            // Joined in the middle of a wave, or moved: the scene is live.
            if (fighting || s.wave() > 1 || !s.player().equals(entryTile) || entryTicks > ENTRY_MAX_TICKS) {
                entryArmed = false;
            } else {
                return Hold.WALK_ONLY;
            }
        }
        if (s.wave() != Arena.WAVE_ZUK) {
            zukSeen = false;
            zukArmed = false;
            return Hold.NONE;
        }
        boolean zukHere = false;
        for (SimMob m : s.mobs()) {
            zukHere = zukHere || m.type == InfernoNpc.ZUK;
        }
        if (!zukHere) {
            return Hold.NONE;
        }
        if (!zukSeen) {
            // Only a Zuk first seen rising starts the wait: a script started in the middle of the
            // fight must not skip a tick of prayers.
            zukSeen = true;
            zukArmed = zukAnimation == ZUK_RISING_ANIMATION;
            zukTicks = 0;
            zukQuiet = 0;
        }
        if (!zukArmed) {
            return Hold.NONE;
        }
        zukTicks++;
        zukQuiet = zukAnimation == ZUK_RISING_ANIMATION ? 0 : zukQuiet + 1;
        if (zukQuiet >= ZUK_QUIET_TICKS || zukTicks > ZUK_MAX_TICKS) {
            zukArmed = false;
            return Hold.NONE;
        }
        return Hold.ALL;
    }
}
