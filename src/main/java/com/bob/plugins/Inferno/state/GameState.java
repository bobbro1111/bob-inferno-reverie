package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.solver.SimMob;
import com.bob.plugins.Inferno.solver.Tile;

import java.util.List;

/**
 * What the solver is allowed to know: everything here is observed or tracked from what was observed.
 * The solver never touches the client API directly.
 *
 * A snapshot is taken on server tick N and describes the world after N; the plan made from it takes
 * effect in tick N + 1.
 */
public interface GameState {

    final class Pillar {
        private final Tile at;
        private final int size;
        private final int hp;

        public Pillar(Tile at, int size, int hp) {
            this.at = at;
            this.size = size;
            this.hp = hp;
        }

        public Tile at() {
            return at;
        }

        public int size() {
            return size;
        }

        public int hp() {
            return hp;
        }
    }

    /** A Jad attack that has started: the overhead must match {@code style} during {@code checkTick}. */
    final class JadAttack {
        private final int jadIndex;
        private final Style style;
        private final int startTick;
        private final int checkTick;

        public JadAttack(int jadIndex, Style style, int startTick, int checkTick) {
            this.jadIndex = jadIndex;
            this.style = style;
            this.startTick = startTick;
            this.checkTick = checkTick;
        }

        public int jadIndex() {
            return jadIndex;
        }

        public Style style() {
            return style;
        }

        public int startTick() {
            return startTick;
        }

        public int checkTick() {
            return checkTick;
        }
    }

    /** A Zuk-healer spark in the air. {@code landTick} is when the projectile arrives; its 3x3 blast is judged one tick earlier. */
    final class Spark {
        private final int x;
        private final int y;
        private final int landTick;

        public Spark(int x, int y, int landTick) {
            this.x = x;
            this.y = y;
            this.landTick = landTick;
        }

        public int x() {
            return x;
        }

        public int y() {
            return y;
        }

        public int landTick() {
            return landTick;
        }
    }

    final class Gear {
        /** Reach of the main ranged weapon (rune crossbow 7, twisted bow 10). */
        private final int rangedReach;
        /** A blowpipe is carried as a side arm. */
        private final boolean blowpipe;
        /** A mage set is configured and carried. */
        private final boolean mage;
        private final boolean tank;
        /** One-handed ranged weapon with an offhand. */
        private final boolean shield;
        /** Ruby and diamond bolts (e) are both carried and the main weapon fires them. */
        private final boolean bolts;
        /** Twisted bow / bow of Faerdhinen class weapon. */
        private final boolean highDps;
        /** Ticks between shots of the main ranged weapon on rapid. */
        private final int weaponSpeed;

        /** A crossbow-speed weapon. */
        public Gear(
                int rangedReach,
                boolean blowpipe,
                boolean mage,
                boolean tank,
                boolean shield,
                boolean bolts,
                boolean highDps) {
            this(rangedReach, blowpipe, mage, tank, shield, bolts, highDps, 5);
        }

        public Gear(
                int rangedReach,
                boolean blowpipe,
                boolean mage,
                boolean tank,
                boolean shield,
                boolean bolts,
                boolean highDps,
                int weaponSpeed) {
            this.weaponSpeed = weaponSpeed;
            this.rangedReach = rangedReach;
            this.blowpipe = blowpipe;
            this.mage = mage;
            this.tank = tank;
            this.shield = shield;
            this.bolts = bolts;
            this.highDps = highDps;
        }

        public int rangedReach() {
            return rangedReach;
        }

        public int weaponSpeed() {
            return weaponSpeed;
        }

        public boolean blowpipe() {
            return blowpipe;
        }

        public boolean mage() {
            return mage;
        }

        public boolean tank() {
            return tank;
        }

        public boolean shield() {
            return shield;
        }

        public boolean bolts() {
            return bolts;
        }

        public boolean highDps() {
            return highDps;
        }
    }

    final class Zuk {
        private final SimMob zuk;
        private final int hp;
        /** Ticks until Zuk's next attack; 0 or less = unknown. */
        private final int fireIn;
        private final int attackSpeed;
        private final int setTimer;
        private final boolean timerPaused;
        private final boolean hasPaused;
        private final boolean enraged;
        /** The shield has been seen at least once this wave. */
        private final boolean shieldKnown;
        private final boolean shieldAlive;
        /** Destroyed, still sliding for its last ticks. */
        private final boolean shieldDying;
        /** West tile of the five shielded columns. */
        private final int shieldX;
        private final boolean shieldEast;
        /** Ticks the shield still pauses at the end of its track. */
        private final int shieldFrozen;
        private final int westEnd;
        private final int eastEnd;

        public Zuk(
                SimMob zuk,
                int hp,
                int fireIn,
                int attackSpeed,
                int setTimer,
                boolean timerPaused,
                boolean hasPaused,
                boolean enraged,
                boolean shieldKnown,
                boolean shieldAlive,
                boolean shieldDying,
                int shieldX,
                boolean shieldEast,
                int shieldFrozen,
                int westEnd,
                int eastEnd) {
            this.zuk = zuk;
            this.hp = hp;
            this.fireIn = fireIn;
            this.attackSpeed = attackSpeed;
            this.setTimer = setTimer;
            this.timerPaused = timerPaused;
            this.hasPaused = hasPaused;
            this.enraged = enraged;
            this.shieldKnown = shieldKnown;
            this.shieldAlive = shieldAlive;
            this.shieldDying = shieldDying;
            this.shieldX = shieldX;
            this.shieldEast = shieldEast;
            this.shieldFrozen = shieldFrozen;
            this.westEnd = westEnd;
            this.eastEnd = eastEnd;
        }

        public SimMob zuk() {
            return zuk;
        }

        public int hp() {
            return hp;
        }

        public int fireIn() {
            return fireIn;
        }

        public int attackSpeed() {
            return attackSpeed;
        }

        public int setTimer() {
            return setTimer;
        }

        public boolean timerPaused() {
            return timerPaused;
        }

        public boolean hasPaused() {
            return hasPaused;
        }

        public boolean enraged() {
            return enraged;
        }

        public boolean shieldKnown() {
            return shieldKnown;
        }

        public boolean shieldAlive() {
            return shieldAlive;
        }

        public boolean shieldDying() {
            return shieldDying;
        }

        public int shieldX() {
            return shieldX;
        }

        public boolean shieldEast() {
            return shieldEast;
        }

        public int shieldFrozen() {
            return shieldFrozen;
        }

        public int westEnd() {
            return westEnd;
        }

        public int eastEnd() {
            return eastEnd;
        }
    }

    /** Server tick of the snapshot. */
    int tick();

    int wave();

    Tile player();

    /** Ticks until our next attack: 1 or less fires in the coming tick; negative = idle for that long. */
    int attackDelay();

    boolean running();

    /** 0 - 10,000. */
    int runEnergy();

    boolean staminaActive();

    int hp();

    int maxHp();

    int prayer();

    int prayerLevel();

    /** Boosted / drained Ranged level and the base level. */
    int ranged();

    int rangedLevel();

    int defenceLevel();

    /** Boosted / drained Magic level and the base level. A brew drains it like Ranged; a bastion dose does not bring it back. */
    int magic();

    int magicLevel();

    int specialEnergy();

    /** Prayer never drains (true 1-tick flicking). */
    boolean infinitePrayer();

    /** Every Inferno NPC in view (dying ones included), in NPC index order. */
    List<SimMob> mobs();

    List<Pillar> pillars();

    /** Blocks movement: pillars and everything outside the arena. */
    boolean solid(int x, int y);

    /** Blocks line of sight: pillars. */
    boolean blocksSight(int x, int y);

    int doses(Potion potion);

    /** The 3-tick potion timer has run out. */
    boolean canDrink();

    Gear gear();

    /** A freezing ice spell is castable (level, runes, spellbook). */
    boolean canFreeze();

    /** The freeze spell hits a 3x3 (Barrage / Burst). */
    boolean freezeIsArea();

    boolean canBlood();

    /** Null unless Zuk is up. */
    Zuk zuk();

    List<JadAttack> jadAttacks();

    List<Spark> sparks();
}
