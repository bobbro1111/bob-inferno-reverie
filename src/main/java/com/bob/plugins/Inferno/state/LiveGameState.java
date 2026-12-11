package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.solver.SimMob;
import com.bob.plugins.Inferno.solver.Tile;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** One tick's observations, filled in by {@link StateTracker}. */
public final class LiveGameState implements GameState {
    int tick;
    int wave;
    Tile player;
    int attackDelay;
    boolean running;
    int runEnergy;
    boolean staminaActive;
    int hp;
    int maxHp;
    int prayer;
    int prayerLevel;
    int ranged;
    int rangedLevel;
    int defenceLevel;
    int magic;
    int magicLevel;
    int specialEnergy;
    boolean infinitePrayer;
    List<SimMob> mobs = List.of();
    List<Pillar> pillars = List.of();
    final boolean[][] pillarTiles = new boolean[64][64];
    final Map<Potion, Integer> doses = new EnumMap<>(Potion.class);
    boolean canDrink;
    Gear gear;
    boolean canFreeze;
    boolean freezeIsArea;
    boolean canBlood;
    Zuk zuk;
    List<JadAttack> jadAttacks = List.of();
    List<Spark> sparks = List.of();

    @Override public int tick() { return tick; }
    @Override public int wave() { return wave; }
    @Override public Tile player() { return player; }
    @Override public int attackDelay() { return attackDelay; }
    @Override public boolean running() { return running; }
    @Override public int runEnergy() { return runEnergy; }
    @Override public boolean staminaActive() { return staminaActive; }
    @Override public int hp() { return hp; }
    @Override public int maxHp() { return maxHp; }
    @Override public int prayer() { return prayer; }
    @Override public int prayerLevel() { return prayerLevel; }
    @Override public int ranged() { return ranged; }
    @Override public int rangedLevel() { return rangedLevel; }
    @Override public int defenceLevel() { return defenceLevel; }
    @Override public int magic() { return magic; }
    @Override public int magicLevel() { return magicLevel; }
    @Override public int specialEnergy() { return specialEnergy; }
    @Override public boolean infinitePrayer() { return infinitePrayer; }
    @Override public List<SimMob> mobs() { return mobs; }
    @Override public List<Pillar> pillars() { return pillars; }
    @Override public int doses(Potion potion) { return doses.getOrDefault(potion, 0); }
    @Override public boolean canDrink() { return canDrink; }
    @Override public Gear gear() { return gear; }
    @Override public boolean canFreeze() { return canFreeze; }
    @Override public boolean freezeIsArea() { return freezeIsArea; }
    @Override public boolean canBlood() { return canBlood; }
    @Override public Zuk zuk() { return zuk; }
    @Override public List<JadAttack> jadAttacks() { return jadAttacks; }
    @Override public List<Spark> sparks() { return sparks; }

    private static boolean inGrid(int x, int y) {
        return x >= 0 && y >= 0 && x < 64 && y < 64;
    }

    @Override
    public boolean blocksSight(int x, int y) {
        return inGrid(x, y) && pillarTiles[x][y];
    }

    @Override
    public boolean solid(int x, int y) {
        // The arena edge blocks movement.
        if (x < 11 || x > 39 || y < 14 || y > 43) {
            return true;
        }
        return pillarTiles[x][y];
    }
}
