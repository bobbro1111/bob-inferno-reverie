package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Style;
import dev.reverie.api.wrappers.interactive.NPC;

/**
 * One monster as the solver sees it for the coming tick; the values are estimates from {@code MobTracker}.
 *
 * A unit's location is its south-west tile: it occupies x..x+size-1 and y-size+1..y (y grows south).
 */
public final class SimMob {
    public final InfernoNpc type;
    /** Client NPC index: identity across ticks, and the order the server steps NPCs in. */
    public final int index;
    /** Live handle for clicking; null in tests. */
    public final NPC npc;

    public int x;
    public int y;
    public int size;
    public int range;
    public int speed;
    public int maxHit;
    public int hp;
    public int maxHp;

    /** Ticks until it can attack again; 1 or less means it attacks on the coming tick if it can. Negative while idle. */
    public int attackDelay;
    public int frozen;
    public int stunned;
    /** Remaining spawn delay (set mobs on the Zuk wave); 0 once it acts. */
    public int age;
    /** -1 alive, otherwise ticks left of the death countdown. */
    public int dying = -1;
    /** Meleer: ticks left underground; 0 when not digging. */
    public int digTime;
    /** It is hunting the player (as opposed to a pillar, the shield, Jad or Zuk). */
    public boolean onPlayer;
    /** What a mob that is not on the player walks toward (nibbler -> its pillar). */
    public Tile aggroTile;
    /** Blob: a scan is pending and the attack fires when attackDelay runs out. */
    public boolean scanPending;
    /** Blob: overhead it read on its scan; null with scanPending = anything else (coin flip). */
    public Style scanned;
    /**
     * Blob: when it scanned is not known (first sight, just revived, or an expected attack that never
     * showed). {@code scanned} then holds the overhead that was up three ticks before the next tick, which
     * is what it read if it attacks then.
     */
    public boolean phaseUnknown;
    /** It thawed moments ago and cannot be frozen again yet. */
    public boolean freezeImmune;
    /** One of our projectiles is on its way to it. */
    public boolean tagInFlight;

    public SimMob(InfernoNpc type, int index, NPC npc) {
        this.type = type;
        this.index = index;
        this.npc = npc;
        this.size = type.size;
        this.range = type.range;
        this.speed = type.speed;
        this.maxHit = type.maxHit;
        this.maxHp = type.maxHp;
        this.hp = type.maxHp;
    }

    public Tile at() {
        return new Tile(x, y);
    }

    public boolean alive() {
        return dying == -1;
    }

    public boolean is(InfernoNpc other) {
        return type == other;
    }

    @Override
    public String toString() {
        return type.label + "#" + index + "@" + x + "," + y;
    }
}
