package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.solver.SimMob;
import dev.reverie.api.methods.settings.PlayerSettings;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarbitID;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Wave 69 bookkeeping the client does not show: the shield's direction and pause, and the set timer.
 *
 * Set timer: 72 ticks to the first set, then 350 from each spawn (it keeps running while the set is
 * alive). It pauses once Zuk drops below 600 and resumes with +175 below 480.
 */
public final class ZukTracker {

    private static final int PAUSE_AT_ENDS = 5;
    private static final int ENRAGE_CAUTION_HP = 300;

    private boolean started;
    private int setTimer;
    private boolean hasPaused;
    private boolean resumed;
    private boolean enraged;
    private int enragedAttacks;
    private int lastZukDelay = -1;
    private final Set<Integer> knownSetMobs = new HashSet<>();

    private boolean shieldKnown;
    private int shieldX;
    private boolean shieldEast = true;
    private int shieldStill;
    private boolean turnedHere;
    private boolean shieldMoved;
    private int westEnd = 10;
    private int eastEnd = 36;

    public void reset() {
        started = false;
        hasPaused = false;
        resumed = false;
        enraged = false;
        enragedAttacks = 0;
        lastZukDelay = -1;
        knownSetMobs.clear();
        shieldKnown = false;
        shieldEast = true;
        shieldStill = 0;
        turnedHere = false;
        shieldMoved = false;
        westEnd = 10;
        eastEnd = 36;
    }

    public int setTimer() {
        return setTimer;
    }

    /** Returns null while Zuk and the shield have never been seen. */
    public GameState.Zuk update(List<SimMob> mobs) {
        SimMob zuk = last(mobs, InfernoNpc.ZUK);
        SimMob shield = last(mobs, InfernoNpc.SHIELD);
        boolean setSpawned = newSetMob(mobs);
        if (zuk == null && shield == null && !started) {
            return null;
        }
        if (!started) {
            started = true;
            setTimer = Arena.FIRST_SET_TICKS;
        }
        int hp = hitpoints(zuk);
        boolean zukUp = zuk != null && zuk.alive();
        boolean paused = tickSetTimer(hp, zukUp, setSpawned);
        int speed = enraged ? Arena.ZUK_ENRAGED_ATTACK_SPEED : Arena.ZUK_ATTACK_SPEED;
        if (zuk != null) {
            zuk.speed = speed;
        }
        int frozen = shield == null ? 1000 : trackShield(shield);
        int fireIn = fireIn(zuk, hp, zukUp, speed);
        boolean shieldAlive = shield != null && shield.alive();
        boolean shieldDying = shield != null && !shield.alive();
        return new GameState.Zuk(zuk, hp, fireIn, speed, setTimer, paused, hasPaused, enraged,
                shieldKnown, shieldAlive, shieldDying, shieldX, shieldEast, frozen, westEnd, eastEnd);
    }

    private static SimMob last(List<SimMob> mobs, InfernoNpc type) {
        SimMob found = null;
        for (SimMob m : mobs) {
            if (m.type == type) {
                found = m;
            }
        }
        return found;
    }

    /** True on the tick a set ranger or mager is seen for the first time. */
    private boolean newSetMob(List<SimMob> mobs) {
        boolean spawned = false;
        for (SimMob m : mobs) {
            boolean setMob = m.type != InfernoNpc.ZUK && m.type != InfernoNpc.SHIELD && m.npc != null && m.alive()
                    && (m.npc.getId() == NpcID.INFERNO_MAGER_FINALWAVE || m.npc.getId() == NpcID.INFERNO_RANGER_FINALWAVE);
            if (setMob && knownSetMobs.add(m.index)) {
                spawned = true;
            }
        }
        return spawned;
    }

    /** From the HP-bar varbits, scaled to 1200; the health bar is the fallback. Also written back to the mob. */
    private static int hitpoints(SimMob zuk) {
        int hp = PlayerSettings.getBitValue(VarbitID.INFERNO_ZUK_HP);
        int base = PlayerSettings.getBitValue(VarbitID.INFERNO_ZUK_BASE_HP);
        if (hp > 0 && base > 0 && base != 1200) {
            hp = (int) Math.round(hp * 1200.0 / base);
        }
        if (hp <= 0 && zuk != null) {
            hp = zuk.hp;
        }
        if (zuk != null) {
            zuk.hp = hp;
            zuk.maxHp = 1200;
        }
        return hp;
    }

    /** Advances the set timer one tick. Returns true while it is paused (Zuk between 600 and 480). */
    private boolean tickSetTimer(int hp, boolean zukUp, boolean setSpawned) {
        if (zukUp && hp < Arena.ZUK_PAUSE_HP) {
            hasPaused = true;
        }
        if (zukUp && hp < Arena.ZUK_JAD_HP && !resumed) {
            resumed = true;
            setTimer += Arena.SET_RESUME_TICKS;
        }
        if (zukUp && hp < Arena.ZUK_HEALER_HP) {
            enraged = true;
        }
        boolean paused = hasPaused && !resumed;
        if (setSpawned) {
            setTimer = Arena.SET_INTERVAL_TICKS;
        } else if (!paused && zukUp) {
            setTimer--;
            if (setTimer <= 0) {
                setTimer = Arena.SET_INTERVAL_TICKS; // expected spawn; corrected when the set is actually seen
            }
        }
        return paused;
    }

    /** Follows the shield along its track and learns where the track ends. Returns the ticks it still pauses. */
    private int trackShield(SimMob shield) {
        // The solver's shield x is the west tile of the five shielded columns.
        int west = shield.x + Math.floorDiv(shield.size - Arena.SHIELD_WIDTH, 2);
        if (!shieldKnown) {
            shieldKnown = true;
            shieldX = west;
            shieldStill = 0;
        } else if (west != shieldX) {
            shieldEast = west > shieldX;
            shieldX = west;
            shieldStill = 0;
            turnedHere = false;
            shieldMoved = true;
            if (west <= westEnd || west >= eastEnd) {
                // Arrived at an end: it turns and pauses.
                shieldEast = west <= westEnd;
                turnedHere = true;
            }
        } else {
            shieldStill++;
            boolean nearEnd = Math.abs(west - westEnd) <= 3 || Math.abs(west - eastEnd) <= 3;
            if (!turnedHere && shieldMoved && nearEnd) {
                // Stopped short of (or past) where the track was expected to end: learn this end.
                if (shieldEast) {
                    eastEnd = west;
                } else {
                    westEnd = west;
                }
                shieldEast = !shieldEast;
                turnedHere = true;
            }
        }
        return turnedHere ? Math.max(0, PAUSE_AT_ENDS - 1 - shieldStill) : 0;
    }

    /** Ticks until Zuk's next attack; 0 or less = unknown, stay covered every tick. */
    private int fireIn(SimMob zuk, int hp, boolean zukUp, int speed) {
        if (zuk == null) {
            return 1000;
        }
        // The cooldown was counted at 10 ticks; enraged, Zuk fires every 7. A cycle still running at 10
        // reads 0 or less for a few ticks.
        int fireIn = zuk.attackDelay > 0 ? zuk.attackDelay - (Arena.ZUK_ATTACK_SPEED - speed) : zuk.attackDelay;
        if (enraged && lastZukDelay >= 0 && zuk.attackDelay > lastZukDelay) {
            enragedAttacks++;
        }
        lastZukDelay = zuk.attackDelay;
        // The first enraged attack keeps neither rhythm: from 300 hitpoints down the timer is unknown
        // until two attacks have been seen at the enraged speed.
        if (zukUp && hp < ENRAGE_CAUTION_HP && enragedAttacks < 2 && fireIn > 0) {
            return 0;
        }
        return fireIn;
    }
}
