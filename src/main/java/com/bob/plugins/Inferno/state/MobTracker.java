package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.solver.Los;
import com.bob.plugins.Inferno.solver.SimMob;
import com.bob.plugins.Inferno.solver.Tile;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.SpotanimID;
import net.runelite.api.gameval.NpcID;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.wrappers.interactive.Character;
import dev.reverie.api.wrappers.interactive.NPC;
import dev.reverie.api.wrappers.interactive.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rebuilds per-mob state from what the client shows: attack cooldowns (attack animations), freezes (ice
 * impact effect), death countdowns, the blob's scan / attack cycle, the meleer's dig, spawn delays.
 */
public final class MobTracker {

    /** A mob cannot be frozen again for this many ticks after a freeze ends. */
    private static final int FREEZE_IMMUNITY = 5;
    private static final int DIG_TICKS = 5;
    private static final int RESURRECT_PAUSE = 8;
    private static final int NEVER = -100000;

    private static final class Track {
        InfernoNpc type;
        int firstSeen;
        int lastSeen;
        int lastAttack = NEVER;
        /** Animation seen at the previous snapshot. */
        int prevAnimation = -1;
        int frozenUntil = NEVER;
        int immuneUntil = NEVER;
        int deathTick = -1;
        /** Last hitpoints read from a visible health bar; 0 = never read. */
        int lastHp;
        // blob
        boolean scanPending;
        Style scanned;
        int blobDelay;
        boolean hadSight;
        boolean phaseUnknown;
        int blobSynced = NEVER;
        // meleer
        int digStart = -1;
        /** Earliest tick it may attack (after surfacing). */
        int notBefore = NEVER;
        /** Zuk healer: we have hit it, so it has stopped healing Zuk and throws sparks at us instead. */
        boolean tagged;
    }

    private final Map<Integer, Track> tracks = new HashMap<>();
    /** Freeze length of the ice spell we cast last (Barrage 32, Blitz 24, Burst 16, Rush 8). */
    private int freezeTicks = 32;

    public void reset() {
        tracks.clear();
        overheadAt.clear();
    }

    public void freezeSpellCast(int ticks) {
        if (ticks > 0) {
            freezeTicks = ticks;
        }
    }

    private Track track(int index, InfernoNpc type, int tick) {
        Track t = tracks.get(index);
        if (t == null || t.type != type) {
            t = new Track();
            t.type = type;
            t.firstSeen = tick;
            tracks.put(index, t);
        }
        return t;
    }

    /** {@code tick} is the server tick the animation starts in (see StateTracker.onAnimation). */
    public void onAnimation(int npcId, int npcIndex, int animation, int tick) {
        InfernoNpc type = InfernoNpc.of(npcId);
        if (type == null) {
            return;
        }
        Track t = track(npcIndex, type, tick);
        if (type.attackAnimation(animation)) {
            t.lastAttack = tick;
        }
        if (type == InfernoNpc.MAGER && animation == AnimationID.JALAKXIL_RESURRECT) {
            // A reviving mager does not attack for 8 ticks.
            t.notBefore = tick + RESURRECT_PAUSE;
        }
        if (type == InfernoNpc.MELEER) {
            if (animation == AnimationID.JALIMKOT_DIGDOWN) {
                t.digStart = tick;
            } else if (animation == AnimationID.JALIMKOT_DIGUP) {
                t.digStart = -1;
                t.notBefore = tick + DIG_TICKS; // cannot attack for 5 ticks after surfacing
            }
        }
    }

    private static boolean hasFreezeEffect(NPC npc) {
        return Rv.spotAnimations(npc).stream().anyMatch(id -> id == SpotanimID.ICE_BARRAGE_IMPACT || id == SpotanimID.ICE_BLITZ_IMPACT
                || id == SpotanimID.ICE_BURST_IMPACT || id == SpotanimID.ICE_RUSH_IMPACT
                || id == SpotanimID.ICE_BARRAGE_IMPACT_LONG || id == SpotanimID.ICE_BARRAGE_IMPACT_SHORT);
    }

    private static int spawnDelay(NPC npc, InfernoNpc type) {
        int id = npc.getId();
        if (id == NpcID.INFERNO_MAGER_FINALWAVE) {
            return 7;
        }
        if (id == NpcID.INFERNO_RANGER_FINALWAVE) {
            return 9;
        }
        return type == InfernoNpc.ZUK_HEALER ? 2 : 0;
    }

    /**
     * One snapshot of every Inferno NPC, in NPC index order.
     *
     * @param overheadNow the overhead that was up during the tick just played (what a blob scanned)
     * @param tagged      NPC indexes one of our projectiles is flying at
     */
    public List<SimMob> update(List<NPC> npcs, ArenaGrid grid, Player local, Tile playerTile, int tick, int wave,
                               Style overheadNow, Set<Integer> tagged, Los los) {
        remember(tick, overheadNow);
        List<SimMob> out = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        List<Tile> pillars = new ArrayList<>();
        for (NPC npc : npcs) {
            if (InfernoNpc.of(npc.getId()) == InfernoNpc.PILLAR) {
                pillars.add(grid.toSim(Rv.npcTemplate(npc)));
            }
        }
        for (NPC npc : npcs) {
            InfernoNpc type = InfernoNpc.of(npc.getId());
            if (type == null) {
                continue;
            }
            Track t = track(npc.getIndex(), type, tick);
            t.lastSeen = tick;
            seen.add(npc.getIndex());

            SimMob mob = new SimMob(type, npc.getIndex(), npc);
            Tile at = grid.toSim(Rv.npcTemplate(npc));
            mob.x = at.x();
            mob.y = at.y();
            int width = npc.getSize();
            if (width > 0) {
                mob.size = width;
            }
            int pct = Rv.healthPercent(npc);
            if (pct >= 0) {
                mob.hp = (int) Math.ceil(pct * type.maxHp / 100.0);
                t.lastHp = mob.hp;
            } else {
                // Health bar hidden. Zuk's healers and set monsters are never healed, and its shield has one
                // pool of hitpoints for the whole fight, so the last reading stands. Its Jad can be healed,
                // but a full reading there would hide a Jad that is nearly dead.
                boolean keeps = type == InfernoNpc.ZUK_HEALER || type == InfernoNpc.SHIELD
                        || npc.getId() == NpcID.INFERNO_MAGER_FINALWAVE
                        || npc.getId() == NpcID.INFERNO_RANGER_FINALWAVE || npc.getId() == NpcID.INFERNO_JAD_FINALWAVE;
                mob.hp = keeps && t.lastHp > 0 ? t.lastHp : type.maxHp;
            }
            if (type == InfernoNpc.JAD && wave == Arena.WAVE_TRIPLE_JAD) {
                mob.speed = 9;
            }

            // Backup for a missed event: the attack animation appearing where there was none last tick
            // (not "is showing": a ranger's lingers for three ticks).
            int animation = npc.getAnimation();
            if (type.attackAnimation(animation) && !type.attackAnimation(t.prevAnimation) && t.lastAttack < tick - 1) {
                t.lastAttack = tick;
            }
            // Masked attack: when our hit lands on the tick it attacks, the client shows the defend
            // animation instead. In rhythm and on the exact tick its cooldown ends, that counts as the attack.
            if (type != InfernoNpc.BLOB && animation >= 0 && animation == type.defendAnimation()
                    && t.lastAttack != NEVER && tick == t.lastAttack + mob.speed) {
                t.lastAttack = tick;
            }
            t.prevAnimation = animation;
            int idleSince = Math.max(t.firstSeen, t.notBefore);
            mob.attackDelay = t.lastAttack == NEVER ? -(tick - idleSince) : t.lastAttack + mob.speed - tick;
            if (t.notBefore > tick) {
                mob.attackDelay = Math.max(mob.attackDelay, t.notBefore - tick);
            }

            boolean dead = npc.isDead() || pct == 0;
            if (dead && t.deathTick < 0) {
                t.deathTick = tick;
            }
            if (dead) {
                mob.dying = Math.max(1, type.deathTicks() - (tick - t.deathTick));
                mob.hp = 0;
            }

            if (hasFreezeEffect(npc) && t.frozenUntil <= tick && tick >= t.immuneUntil) {
                t.frozenUntil = tick + freezeTicks;
                t.immuneUntil = t.frozenUntil + FREEZE_IMMUNITY;
            }
            mob.frozen = Math.max(0, t.frozenUntil - tick);
            mob.freezeImmune = mob.frozen == 0 && tick < t.immuneUntil;

            mob.stunned = t.firstSeen == tick ? 1 : 0;
            mob.age = Math.max(0, spawnDelay(npc, type) - (tick - t.firstSeen));
            if (type == InfernoNpc.MELEER && t.digStart >= 0) {
                mob.digTime = Math.max(1, DIG_TICKS - (tick - t.digStart));
            }

            boolean facingUs = local != null && npc.isInteracting(local);
            if (type == InfernoNpc.NIBBLER) {
                mob.onPlayer = false;
                mob.aggroTile = huntedPillar(npc, grid, at, pillars);
            } else if (type == InfernoNpc.ZUK_HEALER) {
                // "Facing us" is never true for these. What shows a tag: its health bar, or the flinch animation.
                if (facingUs || (pct >= 0 && pct < 100) || animation == Arena.ZUK_HEALER_FLINCH_ANIMATION) {
                    t.tagged = true;
                }
                mob.onPlayer = t.tagged;
            } else if (type == InfernoNpc.JAD_HEALER) {
                mob.onPlayer = facingUs;
            } else if (wave >= Arena.WAVE_ZUK) {
                mob.onPlayer = facingUs;
            } else {
                mob.onPlayer = true; // waves 1-68: everything that spawns hunts the player
            }
            mob.tagInFlight = tagged.contains(npc.getIndex());

            if (type == InfernoNpc.BLOB && !dead) {
                blob(t, mob, playerTile, tick, overheadNow, los, animation);
            }
            out.add(mob);
        }
        tracks.entrySet().removeIf(e -> !seen.contains(e.getKey()) && tick - e.getValue().lastSeen > 3);
        out.sort(Comparator.comparingInt(m -> m.index));
        return out;
    }

    private static InfernoNpc type(SimMob mob) {
        return mob.type;
    }

    private static Tile huntedPillar(NPC nibbler, ArenaGrid grid, Tile at, List<Tile> pillars) {
        Character facing = nibbler.getInteractingCharacter();
        NPC other = facing instanceof NPC ? (NPC) facing : null;
        if (other != null && InfernoNpc.of(other.getId()) == InfernoNpc.PILLAR) {
            return grid.toSim(Rv.npcTemplate(other));
        }
        Tile nearest = null;
        for (Tile p : pillars) {
            if (nearest == null || p.chebyshev(at) < nearest.chebyshev(at)) {
                nearest = p;
            }
        }
        return nearest;
    }

    /**
     * The blob reads the overhead when it gains line of sight (or its cooldown runs out with line of sight),
     * attacks 3 ticks later with the other style, and scans again 3 ticks after that.
     */
    private void blob(Track t, SimMob mob, Tile playerTile, int tick, Style overheadNow, Los los, int animation) {
        boolean sees = los.mobSeesTile(mob, mob.at(), playerTile);
        if (t.lastAttack != NEVER && t.lastAttack > t.blobSynced) {
            t.blobSynced = t.lastAttack;
            t.scanPending = false;
            t.scanned = null;
            t.phaseUnknown = false; // an attack we saw: the cycle is known again
            t.blobDelay = 3 - (tick - t.lastAttack);
        } else if (!t.phaseUnknown) {
            t.blobDelay--;
            if (t.scanPending && t.blobDelay <= 0 && animation == type(mob).defendAnimation()) {
                // Its attack was due this tick and the defend animation hid it.
                t.lastAttack = tick;
                t.blobSynced = tick;
                t.scanPending = false;
                t.scanned = null;
                t.blobDelay = 3;
            } else if (t.scanPending && t.blobDelay < 0) {
                // The attack it was due did not come: it is off our schedule.
                t.phaseUnknown = true;
            } else if (!t.scanPending && sees && !t.hadSight) {
                // First sight (fresh, revived or newly arrived): it does not always scan on that tick.
                t.phaseUnknown = true;
            } else if (!t.scanPending && sees && t.blobDelay <= 0) {
                t.scanPending = true;
                t.scanned = overheadNow == Style.MAGIC || overheadNow == Style.RANGE ? overheadNow : null;
                t.blobDelay = 3;
            }
        }
        t.hadSight = sees;
        if (t.phaseUnknown) {
            // It attacks 3 ticks after reading the overhead, so if its attack shows next tick, what it read
            // was up two snapshots ago. Answering that every tick is right whenever it scanned.
            Style read = history(tick - 2);
            mob.attackDelay = 1;
            mob.scanPending = true;
            mob.scanned = read == Style.MAGIC || read == Style.RANGE ? read : null;
            mob.phaseUnknown = true;
            return;
        }
        mob.attackDelay = t.blobDelay;
        mob.scanPending = t.scanPending;
        mob.scanned = t.scanned;
    }

    /** Overhead seen active at each of the last few snapshots, by tick. */
    private final Map<Integer, Style> overheadAt = new HashMap<>();

    private void remember(int tick, Style overhead) {
        overheadAt.put(tick, overhead);
        overheadAt.keySet().removeIf(k -> k < tick - 6);
    }

    private Style history(int tick) {
        return overheadAt.get(tick);
    }
}
