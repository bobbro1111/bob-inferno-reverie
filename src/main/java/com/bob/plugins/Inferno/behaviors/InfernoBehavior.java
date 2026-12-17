package com.bob.plugins.Inferno.behaviors;

import com.bob.plugins.Inferno.InfernoConfig;
import com.bob.plugins.Inferno.InfernoHelper;
import com.bob.plugins.Inferno.InventoryPlan;
import com.bob.plugins.Inferno.TaskTracker;
import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.solver.InfernoSolver;
import com.bob.plugins.Inferno.solver.Los;
import com.bob.plugins.Inferno.solver.SimMob;
import com.bob.plugins.Inferno.solver.TickPlan;
import com.bob.plugins.Inferno.solver.Tile;
import com.bob.plugins.Inferno.state.GameState;
import com.bob.plugins.Inferno.state.GearSets;
import com.bob.plugins.Inferno.state.StateTracker;
import com.bob.plugins.Inferno.platform.Coord;
import com.bob.plugins.Inferno.platform.KeepAlive;
import com.bob.plugins.Inferno.platform.Log;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.Unobfuscated;
import dev.reverie.api.methods.magic.Magic;
import net.runelite.api.gameval.ItemID;

import java.util.ArrayList;
import java.util.List;

/**
 * The fight itself: snapshot, solve, dispatch, once per game tick, so the whole tick's actions count
 * against one cap. On Reverie the tick listener only announces the tick; {@link #onTick} runs on the
 * script thread, because client interactions block and must not be made from a listener.
 *
 * Most current build, ported from twilite (~6m solves)
 */
public class InfernoBehavior {
    private static final Log log = Log.get(InfernoBehavior.class);

    public enum Outcome {
        @Unobfuscated
        NONE,
        @Unobfuscated
        COMPLETED,
        @Unobfuscated
        DIED
    }

    private final InfernoConfig config;
    private final StateTracker tracker = new StateTracker();
    private final PrayerBehavior prayers = new PrayerBehavior();
    private final ActionDispatcher dispatcher = new ActionDispatcher(tracker, prayers);
    private final TraceLogger traceLog;
    private InfernoSolver solver = new InfernoSolver();

    private volatile TickPlan lastPlan;
    private volatile GameState lastState;
    private volatile boolean inside;
    private boolean setupLogged;
    private boolean hadCape;
    private volatile Outcome outcome = Outcome.NONE;

    public InfernoBehavior(InfernoConfig config) {
        this.config = config;
        this.traceLog = new TraceLogger(config, tracker, prayers, dispatcher);
    }

    /** Ticks an ordered, ready attack may fail to fire, standing still with the target in reach, before a real click is forced. */
    private static final int STARVED_ATTACK_TICKS = 6;
    private final KeepAlive keepAlive = new KeepAlive();
    private final SceneGate sceneGate = new SceneGate();
    private SceneGate.Hold lastHold = SceneGate.Hold.NONE;
    /** Consecutive ticks an attack was ordered, ready and in reach from a tile we did not leave, and did not fire. */
    private int stalledAttackTicks;
    private Tile lastTile;
    /** Real clicks asked for in a row for a stalled attack without the weapon firing once in between. */
    private int stallsInARow;
    /** After this many the click is not what is missing: the quiver is checked and the stall is reported. */
    private static final int STALLS_BEFORE_CHECK = 3;
    /** A stall that goes on is reported again every this many requests (about five minutes). */
    private static final int STALL_REPORT_EVERY = 30;
    /** Why the run cannot go on; null while it can. The script stops on it. */
    private volatile String fatal;

    /** The run cannot go on (out of ammunition): the reason, or null. */
    public String fatal() {
        return fatal;
    }

    /** The game logged us out and back in (idle logout, connection loss): real input is needed before attacks work again. */
    public void onRelogin() {
        keepAlive.request("re-login");
    }

    public boolean inside() {
        return inside;
    }

    public StateTracker tracker() {
        return tracker;
    }

    public void reset() {
        keepAlive.reset();
        sceneGate.reset();
        lastHold = SceneGate.Hold.NONE;
        stalledAttackTicks = 0;
        lastTile = null;
        tracker.reset();
        prayers.reset();
        dispatcher.reset();
        solver = new InfernoSolver();
        lastPlan = null;
        lastState = null;
        inside = false;
        outcome = Outcome.NONE;
        stallsInARow = 0;
        fatal = null;
        warning = null;
    }

    public Outcome outcome() {
        return outcome;
    }

    public void clearOutcome() {
        outcome = Outcome.NONE;
    }

    private static boolean hasInfernalCape() {
        return Rv.has(ItemID.INFERNAL_CAPE);
    }

    public void onWaveMessage(int wave) {
        tracker.onWaveMessage(wave);
    }

    /** Listener thread: an NPC's animation changed. */
    public void onNpcAnimation(int npcId, int npcIndex, int animation) {
        if (inside) {
            tracker.onNpcAnimation(npcId, npcIndex, animation);
        }
    }

    /** Listener thread: our own animation changed. */
    public void onPlayerAnimation(int animation) {
        if (inside) {
            tracker.onPlayerAnimation(animation);
        }
    }

    /** Script thread, once per game tick. */
    public void onTick(int tick) {
        boolean now = InfernoHelper.inInferno();
        if (!now) {
            if (inside) {
                // An Infernal cape we did not go in with means the run was completed.
                outcome = !hadCape && hasInfernalCape() ? Outcome.COMPLETED : Outcome.DIED;
                log.info("Left the Inferno on wave {}: {}", tracker.wave(), outcome);
                Outcome keep = outcome;
                reset();
                outcome = keep;
            }
            return;
        }
        if (!inside) {
            inside = true;
            hadCape = hasInfernalCape();
            outcome = Outcome.NONE;
            setupLogged = false;
            sceneGate.entered();
        }
        try {
            GameState s = tracker.snapshot(config, tick);
            if (s == null) {
                TaskTracker.set("Locating the arena");
                return;
            }
            if (!setupLogged) {
                setupLogged = true;
                traceLog.setup(s);
            }
            checkSpells(s);
            solver.bloodHeal = config.bloodHeal();
            solver.specHeal = config.blowpipeSpec();
            solver.supplies.bastionReserve = config.bastionReserve();
            solver.supplies.boostDosesForZuk = config.boostDosesForZuk();
            solver.supplies.staminaReserve = config.staminaReserve();
            prayers.alwaysOffensive = config.alwaysOffensive();
            solver.specHealMissing = config.blowpipeSpecMissingHp();
            solver.sparkEvasion = config.sparkEvasion();
            solver.leaveMager = config.leaveMager();
            solver.leaveShield = config.leaveShield();
            solver.healerTiming = config.zukHealerTiming();
            solver.tagMayCostShieldHit = config.zukPullMayCostShield();
            solver.supplies.restoreForMagic = config.restoreMagic();
            solver.offTicking = config.offTick();
            solver.supplies.brewAtHpOverride = config.brewAtHp();

            TickPlan plan = solver.act(s);
            lastPlan = plan;
            lastState = s;
            if (config.prayerOnly()) {
                // Prayer only: the player picks the targets, so the offensive prayer follows what they are doing.
                plan.offensiveTier = Rv.engaged() ? 2 : 0;
                plan.offensiveMagic = Magic.isAutocasting();
                dispatcher.prayersOnly(plan, s, config.prayerMode());
                TaskTracker.set("Prayer only");
            } else {
                SceneGate.Hold hold = sceneGate.update(s, zukAnimation(s));
                if (hold == SceneGate.Hold.WALK_ONLY && plan.moveTo == null) {
                    hold = SceneGate.Hold.NONE; // nothing to probe the scene with: send the plan
                }
                if (hold != lastHold) {
                    log.info("[inferno-scene] t={} wave {}: {}", tick, s.wave(),
                            hold == SceneGate.Hold.NONE ? "scene is live, sending actions"
                                    : hold == SceneGate.Hold.WALK_ONLY ? "just entered: only the walk is sent until it moves us"
                                    : "Zuk is rising: nothing is sent until it has finished");
                    lastHold = hold;
                }
                if (hold == SceneGate.Hold.ALL) {
                    dispatcher.skip();
                    TaskTracker.set("Waiting for the scene");
                } else if (hold == SceneGate.Hold.WALK_ONLY) {
                    dispatcher.walkOnly(plan, s);
                    TaskTracker.set("Waiting for the scene");
                } else {
                    dispatcher.execute(plan, s, config.prayerMode());
                    TaskTracker.set(plan.task.isEmpty() ? "Fighting" : plan.task);
                }
            }
            if (config.tickTrace()) {
                traceLog.tick(s, plan);
            }
            // An attack that has been ordered, ready and in reach for several ticks without firing is the
            // "no real input" stall: ask for a real click now instead of waiting for the interval.
            // Ticks spent walking to a target that is out of reach do not count.
            boolean stalled = !config.prayerOnly() && lastHold == SceneGate.Hold.NONE && attackStalled(plan, s);
            stalledAttackTicks = stalled ? stalledAttackTicks + 1 : 0;
            lastTile = s.player();
            if (s.attackDelay() > 0) {
                stallsInARow = 0; // the weapon fired
            }
            if (stalledAttackTicks >= STARVED_ATTACK_TICKS) {
                keepAlive.request("attack in reach not firing for " + stalledAttackTicks + " ticks");
                stalledAttackTicks = 0;
                stallsInARow++;
                reportStall(plan, s);
            }
            keepAlive.afterTick(tick, dispatcher.lastDispatchMillis());
        } catch (RuntimeException e) {
            log.error("Inferno tick failed", e);
        }
    }

    /**
     * Real clicks have not brought the attack back, so input is not what is missing. An empty quiver
     * with no bolts left to load ends the run: nothing can fire, and praying on until the six-hour
     * logout helps nobody. Anything else is reported with what the weapon and quiver hold and goes on.
     */
    private void reportStall(TickPlan plan, GameState s) {
        if (stallsInARow < STALLS_BEFORE_CHECK) {
            return;
        }
        if (!plan.blowpipe && tracker.gear().outOfAmmunition()) {
            fatal = "Out of ammunition on wave " + tracker.wave();
            log.error("[inferno-stall] t={} wave {}: the quiver is empty and no ruby or diamond bolts are left; stopping", s.tick(), tracker.wave());
            return;
        }
        if (stallsInARow == STALLS_BEFORE_CHECK || stallsInARow % STALL_REPORT_EVERY == 0) {
            log.warn("[inferno-stall] t={} wave {}: {} real clicks in a row and the attack on {} still has not fired"
                            + " | weapon={} quiver={} ruby={} diamond={} blowpipePlanned={} gap={} reach={}",
                    s.tick(), tracker.wave(), stallsInARow, plan.target.type, tracker.gear().rangedWeapon(), GearSets.quiver(),
                    GearSets.rubyBolts(), GearSets.diamondBolts(), plan.blowpipe, Los.gap(s.player(), plan.target), s.gear().rangedReach());
        }
    }

    /** This tick's plan is a weapon attack that could have fired on the last tick already: ready, in reach, and we stood still. */
    private boolean attackStalled(TickPlan plan, GameState s) {
        if (plan.target == null || plan.spell != null || plan.moveTo != null || s.attackDelay() >= 0) {
            return false;
        }
        if (lastTile == null || !lastTile.equals(s.player())) {
            return false;
        }
        int reach = plan.blowpipe ? BLOWPIPE_REACH : s.gear().rangedReach();
        return Los.gap(s.player(), plan.target) <= reach;
    }

    private static final int BLOWPIPE_REACH = 5;

    private static int zukAnimation(GameState s) {
        if (s.wave() != Arena.WAVE_ZUK) {
            return -1;
        }
        for (SimMob m : s.mobs()) {
            if (m.type == InfernoNpc.ZUK && m.npc != null) {
                return m.npc.getAnimation();
            }
        }
        return -1;
    }

    /** What is wrong with the spell setup, for the status panel; null when nothing is. */
    private volatile String warning;

    public String warning() {
        return warning;
    }

    /**
     * Freezing and blood healing need a mage loadout and a spell the client reports as castable. Without
     * them the run still goes on with the weapon alone, which is rarely what was meant, so it is said
     * on the status panel (the settings window is closed by now) and once in the log each time it changes.
     */
    private void checkSpells(GameState s) {
        boolean ancient = tracker.spells().ancient();
        String now = null;
        if (!s.gear().mage()) {
            if (ancient || InventoryPlan.runePouchCarried()) {
                now = "No mage loadout set: ice and blood spells will not be cast.";
            }
        } else if (!ancient) {
            now = "Mage loadout set, but not on the Ancient spellbook: no spells will be cast.";
        } else if (tracker.spells().ice() == null) {
            now = "No ice spell can be cast: check runes and Magic level (Ice burst and rush need chaos runes).";
        }
        if (now != null && !now.equals(warning)) {
            log.warn("[inferno-setup] WARNING t={} wave {}: {}", s.tick(), tracker.wave(), now);
        }
        warning = now;
    }

    public String wave() {
        int wave = tracker.wave();
        return wave > 0 ? String.valueOf(wave) : "-";
    }

    public String overhead() {
        TickPlan plan = lastPlan;
        Style shown = prayers.shownOverhead();
        if (plan == null || shown == null) {
            return "-";
        }
        String name = shown == Style.MAGIC ? "Magic" : shown == Style.RANGE ? "Missiles" : "Melee";
        return plan.overhead == null ? name + " (held)" : name + " (" + plan.prayerReason + ")";
    }

    /** Overlay "Next Zuk Set": time until the next ranger + mager pair spawns. Wave 69 only. */
    public String setTimer() {
        GameState s = lastState;
        if (s == null || s.wave() != Arena.WAVE_ZUK || s.zuk() == null) {
            return "N/A";
        }
        if (!s.zuk().shieldAlive()) {
            return "none (shield down)";
        }
        int ticks = s.zuk().setTimer();
        int seconds = (int) Math.round(ticks * 0.6);
        String paused = s.zuk().timerPaused() ? ", paused" : "";
        return String.format("%d ticks (%d:%02d%s)", ticks, seconds / 60, seconds % 60, paused);
    }

    public String actions() {
        int deferred = dispatcher.deferredSwaps();
        return dispatcher.actionsLastTick() + "/" + ActionDispatcher.MAX_ACTIONS + (deferred > 0 ? " (" + deferred + " swaps deferred)" : "");
    }

    /** Template-space coordinate; the overlay converts it to the loaded instance when drawing. */
    private Coord world(Tile tile) {
        return tracker.grid().toWorld(tile);
    }

    private boolean markers() {
        return inside && config.tileMarkers() && tracker.grid().calibrated();
    }

    /** The tile the solver is heading for (or standing on). */
    public List<Coord> goalTiles() {
        TickPlan plan = lastPlan;
        if (!markers() || plan == null) {
            return List.of();
        }
        Tile goal = plan.goal != null ? plan.goal : plan.moveTo;
        return goal == null ? List.of() : List.of(world(goal));
    }

    /** The five columns by three rows Zuk cannot hit, for the tick the next plan takes effect in. */
    public List<Coord> shieldSpan() {
        GameState s = lastState;
        if (!markers() || s == null || s.zuk() == null || !s.zuk().shieldKnown() || solver.shieldWestNextTick < 0) {
            return List.of();
        }
        int west = solver.shieldWestNextTick;
        // Rows 14-16 in solver space, five columns from the west one.
        List<Coord> out = new ArrayList<>();
        for (int x = west; x < west + Arena.SHIELD_WIDTH; x++) {
            for (int y = Arena.LANE_Y; y <= Arena.SHIELD_MAX_Y; y++) {
                out.add(world(new Tile(x, y)));
            }
        }
        return out;
    }

    /** Every tile inside the 3x3 blast of a spark that is in the air. */
    public List<Coord> sparkTiles() {
        GameState s = lastState;
        if (!markers() || s == null) {
            return List.of();
        }
        List<Coord> out = new ArrayList<>();
        for (GameState.Spark spark : s.sparks()) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    out.add(world(new Tile(spark.x() + dx, spark.y() + dy)));
                }
            }
        }
        return out;
    }
}
