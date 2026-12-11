package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.InfernoConfig;
import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.data.PrayerMode;
import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.solver.Los;
import com.bob.plugins.Inferno.solver.SimMob;
import com.bob.plugins.Inferno.solver.Tile;
import com.bob.plugins.Inferno.platform.AttackTimer;
import com.bob.plugins.Inferno.platform.Coord;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.Client;
import dev.reverie.api.methods.combat.Combat;
import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.interactive.GraphicsObjects;
import dev.reverie.api.methods.interactive.NPCs;
import dev.reverie.api.methods.interactive.Projectiles;
import dev.reverie.api.methods.prayer.Prayer;
import dev.reverie.api.methods.skills.Skill;
import dev.reverie.api.methods.skills.Skills;
import dev.reverie.api.methods.walking.impl.Walking;
import dev.reverie.api.wrappers.graphics.GraphicsObject;
import dev.reverie.api.wrappers.graphics.Projectile;
import dev.reverie.api.wrappers.interactive.Entity;
import dev.reverie.api.wrappers.interactive.NPC;
import dev.reverie.api.wrappers.interactive.Player;
import com.bob.plugins.Inferno.platform.Log;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Owns every tracker and turns the live client into one {@link GameState} per server tick. */
public final class StateTracker {
    private static final Log log = Log.get(StateTracker.class);
    /** Rows a spark can be aimed at (14-17), with one spare either side. */
    private static final int SPARK_ROW_MIN = Arena.LANE_Y - 1;
    private static final int SPARK_ROW_MAX = Arena.SPARK_MAX_Y + 1;

    /** Ticks until a projectile lands, from its end cycle (30 client cycles to a tick), rounded up. */
    static int ticksLeft(Projectile p) {
        int cycles = p.getEndCycle() - Client.getGameCycle();
        return cycles <= 0 ? 0 : (cycles + Rv.CYCLES_PER_TICK - 1) / Rv.CYCLES_PER_TICK;
    }

    /** Every projectile and ground effect on every tick of the healer phase, in solver tiles. */
    private void dumpHealerPhase(List<Projectile> projectiles, int tick, int sparksFound) {
        StringBuilder sb = new StringBuilder("[inferno-zuk] t=").append(tick).append(" sparks=").append(sparksFound).append(" | projectiles");
        for (Projectile p : projectiles) {
            Tile land = grid.toSim(Rv.template(p.getTargetTile()));
            Entity target = p.getTargetEntity();
            sb.append(' ').append(p.getId()).append('>').append(land.x()).append(',').append(land.y()).append('+').append(ticksLeft(p))
                    .append(target instanceof NPC ? "(npc " + ((NPC) target).getId() + ")" : target instanceof Player ? "(player)" : "(tile)");
        }
        sb.append(" | effects");
        for (GraphicsObject e : GraphicsObjects.all()) {
            Tile at = grid.toSim(Rv.template(e.getTile()));
            sb.append(' ').append(e.getId()).append('@').append(at.x()).append(',').append(at.y());
        }
        log.info(sb.toString());
    }

    /** An animation change seen by the client's listener thread, kept until the next snapshot. */
    private static final class AnimEvent {
        final boolean player;
        final int npcId;
        final int npcIndex;
        final int animation;
        final int tick;

        AnimEvent(boolean player, int npcId, int npcIndex, int animation, int tick) {
            this.player = player;
            this.npcId = npcId;
            this.npcIndex = npcIndex;
            this.animation = animation;
            this.tick = tick;
        }
    }

    private final ConcurrentLinkedQueue<AnimEvent> events = new ConcurrentLinkedQueue<>();
    private final AttackTimer attackTimer = new AttackTimer();
    /** The last tick the tick listener announced; animation events after it belong to the next one. */
    private volatile int lastTickSeen = -1;

    private final ArenaGrid grid = new ArenaGrid();
    private final MobTracker mobTracker = new MobTracker();
    private final JadTracker jadTracker = new JadTracker();
    private final ZukTracker zukTracker = new ZukTracker();
    private final DebugIdLogger debug = new DebugIdLogger();
    private final GearSets gear = new GearSets();
    private final Spells spells = new Spells();
    private final Los los = new Los();

    private int chatWave;
    private int wave;
    private int lastDrinkTick = -100;
    private int lastSnapshotTick = -1;
    private int idleTicks;
    private boolean debugIds = true;

    public ArenaGrid grid() {
        return grid;
    }

    public GearSets gear() {
        return gear;
    }

    public Spells spells() {
        return spells;
    }

    public int wave() {
        return wave;
    }

    public int setTimer() {
        return zukTracker.setTimer();
    }

    /** Leaving the Inferno (or starting the plugin): forget everything about the last run. */
    public void reset() {
        mobTracker.reset();
        jadTracker.reset();
        zukTracker.reset();
        debug.reset();
        attackTimer.reset();
        events.clear();
        chatWave = 0;
        wave = 0;
        lastSnapshotTick = -1;
        idleTicks = 0;
    }

    public void onWaveMessage(int newWave) {
        if (newWave < chatWave) {
            reset(); // a new run
        }
        chatWave = newWave;
        wave = newWave;
    }

    /** Called by the tick listener (client thread) as each game tick arrives. */
    public void onTickSeen(int tick) {
        lastTickSeen = tick;
    }

    // Animation events of tick N arrive before the tick event of N, while the tick counter still reads
    // N - 1: an event belongs to the tick after the last one announced. They come in on the client's
    // thread, so they are queued here and applied by the script thread at the next snapshot.
    private int eventTick() {
        int seen = lastTickSeen;
        return (seen >= 0 ? seen : Rv.tick()) + 1;
    }

    public void onNpcAnimation(int npcId, int npcIndex, int animation) {
        events.add(new AnimEvent(false, npcId, npcIndex, animation, eventTick()));
    }

    public void onPlayerAnimation(int animation) {
        events.add(new AnimEvent(true, -1, -1, animation, eventTick()));
    }

    private void drainEvents() {
        AnimEvent e;
        while ((e = events.poll()) != null) {
            if (e.player) {
                attackTimer.onAnimation(e.animation, e.tick);
                continue;
            }
            mobTracker.onAnimation(e.npcId, e.npcIndex, e.animation, e.tick);
            jadTracker.onAnimation(e.npcId, e.npcIndex, e.animation, e.tick);
            if (debugIds) {
                debug.animation(e.npcId, e.animation, wave, e.tick);
            }
        }
    }

    public void drank(int tick) {
        lastDrinkTick = tick;
    }

    public void freezeSpellCast(int freezeTicks) {
        mobTracker.freezeSpellCast(freezeTicks);
    }

    private static Style styleOf(Prayer overhead) {
        if (overhead == Prayer.PROTECT_FROM_MAGIC) {
            return Style.MAGIC;
        }
        if (overhead == Prayer.PROTECT_FROM_MISSILES) {
            return Style.RANGE;
        }
        return overhead == Prayer.PROTECT_FROM_MELEE ? Style.MELEE : null;
    }

    /** Null when the world is not available or the arena could not be located yet. */
    public GameState snapshot(InfernoConfig config, int tick) {
        Player local = Rv.local();
        Coord playerCoord = Rv.playerTemplate();
        if (local == null || playerCoord == null) {
            return null;
        }
        debugIds = config.debugIds();
        drainEvents();
        List<NPC> npcs = NPCs.all();
        List<Projectile> projectiles = Projectiles.all();
        if (!locateArena(npcs, playerCoord)) {
            return null;
        }

        LiveGameState st = new LiveGameState();
        st.tick = tick;
        st.wave = wave;
        st.player = grid.toSim(playerCoord);
        st.infinitePrayer = config.prayerMode() == PrayerMode.ONE_TICK;
        st.pillars = readPillars(npcs, st);
        los.reset(st);

        Set<Integer> tagged = new HashSet<>();
        st.sparks = readProjectiles(projectiles, local, tick, tagged);

        List<SimMob> mobs = mobTracker.update(npcs, grid, local, st.player, tick, wave, styleOf(Rv.overhead()), tagged, los);
        mobs.removeIf(m -> m.type == InfernoNpc.PILLAR || m.type == InfernoNpc.PILLAR_DYING);
        st.mobs = mobs;
        st.zuk = zukTracker.update(mobs);
        if (wave == Arena.WAVE_ZUK && mobs.stream().anyMatch(m -> m.type == InfernoNpc.ZUK_HEALER)) {
            dumpHealerPhase(projectiles, tick, st.sparks.size());
        }
        st.jadAttacks = jadTracker.pending(tick);

        readPlayer(local, tick, st);
        lastSnapshotTick = tick;

        gear.load(config.rangedLoadout(), config.mageLoadout(), config.tankLoadout());
        st.gear = gear.info(config.weaponRange());
        spells.refresh();
        st.canFreeze = spells.ice() != null;
        st.freezeIsArea = spells.ice() != null && spells.ice().area();
        st.canBlood = spells.blood() != null;

        if (debugIds) {
            try {
                debug.scan(npcs, projectiles, grid, wave, tick);
            } catch (RuntimeException e) {
                log.debug("id scan failed", e);
            }
        }
        return st;
    }

    /** Calibrates the grid and settles the wave number. False while the arena cannot be located. */
    private boolean locateArena(List<NPC> npcs, Coord playerCoord) {
        List<Coord> pillarCoords = new ArrayList<>();
        NPC zukNpc = null;
        boolean zukWave = false;
        int jads = 0;
        for (NPC npc : npcs) {
            InfernoNpc type = InfernoNpc.of(npc.getId());
            if (type == InfernoNpc.PILLAR) {
                pillarCoords.add(Rv.npcTemplate(npc));
            } else if (type == InfernoNpc.ZUK) {
                zukNpc = npc;
                zukWave = true;
            } else if (type == InfernoNpc.SHIELD) {
                zukWave = true;
            } else if (type == InfernoNpc.JAD && !npc.isDead()) {
                jads++;
            }
        }
        grid.calibrateFromPillars(pillarCoords, playerCoord);
        if (!grid.calibrated() && zukNpc != null) {
            grid.calibrateFromZuk(Rv.npcTemplate(zukNpc));
        }
        if (!grid.calibrated()) {
            return false;
        }
        // The chat message, corrected by what is standing in the arena.
        int inferred = zukWave ? Arena.WAVE_ZUK
                : jads >= 2 ? Arena.WAVE_TRIPLE_JAD
                : jads == 1 && chatWave < Arena.WAVE_JAD ? Arena.WAVE_JAD : chatWave;
        // Never goes down inside a run: Zuk's death must not turn wave 69 back into a Jad wave.
        wave = Math.max(wave, Math.max(chatWave, inferred));
        if (wave == 0) {
            wave = 1;
        }
        return true;
    }

    private List<GameState.Pillar> readPillars(List<NPC> npcs, LiveGameState st) {
        List<GameState.Pillar> pillars = new ArrayList<>();
        for (NPC npc : npcs) {
            if (InfernoNpc.of(npc.getId()) != InfernoNpc.PILLAR || npc.isDead()) {
                continue;
            }
            Tile at = grid.toSim(Rv.npcTemplate(npc));
            int size = Math.max(1, npc.getSize());
            int pct = Rv.healthPercent(npc);
            pillars.add(new GameState.Pillar(at, size, pct < 0 ? 255 : (int) Math.ceil(pct * 255 / 100.0)));
            for (int x = at.x(); x < at.x() + size; x++) {
                for (int y = at.y() - size + 1; y <= at.y(); y++) {
                    if (x >= 0 && y >= 0 && x < 64 && y < 64) {
                        st.pillarTiles[x][y] = true;
                    }
                }
            }
        }
        return pillars;
    }

    /** Adds the NPCs our own projectiles are flying at to {@code tagged}; returns the Zuk healers' sparks in the air. */
    private List<GameState.Spark> readProjectiles(List<Projectile> projectiles, Player local, int tick, Set<Integer> tagged) {
        List<GameState.Spark> sparks = new ArrayList<>();
        dev.reverie.api.methods.map.Tile here = Rv.playerTile();
        for (Projectile p : projectiles) {
            Entity source = p.getOriginEntity();
            Entity target = p.getTargetEntity();
            // Reverie reports no source for our shots, so a projectile that starts on our tile and
            // flies at an NPC is ours too.
            boolean fromOurTile = source == null && here != null && p.getOriginTile() != null
                    && p.getOriginTile().tileDistance(here) <= 1;
            boolean ours = fromOurTile || (source instanceof Player && ((Player) source).getIndex() == local.getIndex());
            if (ours && target instanceof NPC) {
                tagged.add(((NPC) target).getIndex());
            }
            // A projectile may carry no source: a spark is then the healers' projectile aimed at a
            // lane tile instead of an NPC.
            boolean fromHealer = source instanceof NPC && InfernoNpc.of(((NPC) source).getId()) == InfernoNpc.ZUK_HEALER;
            if (wave == Arena.WAVE_ZUK && (fromHealer || p.getId() == Arena.ZUK_HEALER_PROJECTILE) && !(target instanceof NPC)) {
                Tile land = grid.toSim(Rv.template(p.getTargetTile()));
                if (land.y() >= SPARK_ROW_MIN && land.y() <= SPARK_ROW_MAX) {
                    sparks.add(new GameState.Spark(land.x(), land.y(), tick + ticksLeft(p)));
                }
            }
        }
        return sparks;
    }

    private void readPlayer(Player local, int tick, LiveGameState st) {
        attackTimer.poll(local.getAnimation(), Rv.engaged(), tick);
        int cooldown = attackTimer.cooldown(tick);
        idleTicks = cooldown > 0 ? 0 : idleTicks + 1;
        st.attackDelay = cooldown > 0 ? cooldown : -idleTicks;
        st.running = Walking.isRunEnabled();
        st.runEnergy = Walking.getRunEnergy() * 100;
        st.staminaActive = Walking.isStaminaActive();
        st.hp = Skills.getBoostedLevel(Skill.HITPOINTS);
        st.maxHp = Skills.getRealLevel(Skill.HITPOINTS);
        st.prayer = Skills.getBoostedLevel(Skill.PRAYER);
        st.prayerLevel = Skills.getRealLevel(Skill.PRAYER);
        st.ranged = Skills.getBoostedLevel(Skill.RANGED);
        st.rangedLevel = Skills.getRealLevel(Skill.RANGED);
        st.defenceLevel = Skills.getRealLevel(Skill.DEFENCE);
        st.magic = Skills.getBoostedLevel(Skill.MAGIC);
        st.magicLevel = Skills.getRealLevel(Skill.MAGIC);
        st.specialEnergy = Combat.getSpecialPercentage();
        for (Potion potion : Potion.values()) {
            int total = 0;
            int[] ids = potion.ids();
            for (int i = 0; i < ids.length; i++) {
                total += Inventory.count(ids[i]) * (i + 1);
            }
            st.doses.put(potion, total);
        }
        st.canDrink = tick - lastDrinkTick >= 3;
    }
}
