package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.state.GameState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Set;

/**
 * Waves 1-66. Each tick: supplies, freezing nibblers while they are bunched up, pricing every candidate
 * tile by projecting the next ticks, then a target and the overhead.
 */
public class WaveSolver {

    protected static final int SPELL_RANGE = 10;
    protected static final int BLOWPIPE_RANGE = 5;
    /** Ticks without an attack of our own before the stack-break / peek fallbacks kick in. */
    private static final int STARVED_TICKS = 30;
    /** Ticks projected for every candidate tile. */
    private static final int HORIZON = 24;
    /** Ticks looked ahead when judging an off-tick step: three attack cycles. */
    private static final int OFF_TICK_HORIZON = 13;
    /** Centre of the 3x3 block nibblers spawn in. */
    private static final Tile NIBBLER_SPAWN = new Tile(20, 26);
    /** North pillar "tile A": west side, two tiles north of the pillar. */
    private static final Tile HOME = new Tile(28, 17);
    /**
     * A tile under a mob looks free in the projection (the mob cannot attack from there), but the mob
     * steps off within a few ticks and attacks at once from the tile next to us. When a meleer surfaces
     * on top of us every way out starts under it, so the projection's own price for being under a mob
     * is the same for every tile; this one is only for walking to a tile that is under a mob now.
     */
    private static final double UNDER_DESTINATION_COST = 100_000;
    /** A meleer digs once it has gone 38-50 ticks without attacking. Kill it before that. */
    private static final int DIG_SOON = -24;
    /** Prayer points the budget never plans to spend: five restore doses' worth. */
    private static final int PRAYER_FLOOR = 170;
    /** Heal casts stop this close to full. */
    private static final int HEAL_MARGIN = 4;
    /** While only harmless mobs are left, brews wait for this instead of the usual threshold. */
    private static final int SAFE_BREW_AT = 25;
    /** Diamond bolts below this fraction of the target's hitpoints: a ruby proc scales with what is left. */
    private static final double DIAMOND_BELOW = 0.5;
    /** Ruby bolts (e) only on targets with at least this many maximum hitpoints (mager 220). */
    private static final int RUBY_MIN_HP = 200;

    // Bloblets first; the mager before everything it could revive.
    private static final List<InfernoNpc> TARGET_PRIORITY = List.of(
            InfernoNpc.BLOBLET_RANGE, InfernoNpc.BLOBLET_MAGE, InfernoNpc.BLOBLET_MELEE,
            InfernoNpc.MAGER, InfernoNpc.RANGER, InfernoNpc.MELEER, InfernoNpc.BAT, InfernoNpc.BLOB);
    /** Freeze order: meleers, blobs, then (stack break) the ranger before the mager. */
    private static final List<InfernoNpc> FREEZE_ORDER = List.of(InfernoNpc.MELEER, InfernoNpc.BLOB, InfernoNpc.RANGER);

    /** Spend the blowpipe special on healing whenever it is charged and this many hitpoints are missing. */
    public boolean specHeal = true;
    public int specHealMissing = 20;
    /** Heal with a blood spell off mobs that cannot hurt us. */
    public boolean bloodHeal = true;
    /** Step off for one tick to separate heavy hitters that are due on the same tick. */
    public boolean offTicking = true;

    protected final Los los = new Los();
    protected final Threats threats = new Threats(los);
    protected final PrayerPlanner prayers = new PrayerPlanner(threats);
    protected GameState s;
    protected TickPlan plan;
    protected PrayerPlanner.Decision decision;

    protected Tile goal;
    protected int idleTicks;
    protected int dwell;
    protected boolean peekMode;
    protected int wave = -1;
    protected int waveTick;
    protected boolean castThisTick;
    protected int hpAtTickStart = 99;
    protected int breakingUntil = -1;
    protected int offTickReadyAt;
    /** NPC index the blowpipe special is being lined up on, and the tick that commitment lapses. */
    protected int specHealIndex = -1;
    protected int specHealUntil = -1;
    protected int specStall;
    protected int specBlockedUntil = -1;

    protected BuildProfile build;
    public final Supplies supplies = new Supplies();

    public TickPlan act(GameState state) {
        begin(state);
        List<SimMob> hostiles = Threats.hostileMobs(s);
        List<SimMob> nibblers = nibblers();
        drinkPotions(!hostiles.isEmpty());
        updateStackBreak(hostiles);

        castThisTick = false;
        if (hostiles.isEmpty() && nibblers.isEmpty()) {
            betweenWaves();
        } else {
            // A loose meleer about to reach us outranks the nibblers; otherwise nibblers first while bunched up.
            if (build.freeze) {
                castThisTick = tryFreeze(hostiles, true);
            }
            if (!castThisTick && !nibblers.isEmpty()) {
                castThisTick = tryBarrage(nibblers);
            }
            if (!castThisTick && build.freeze) {
                castThisTick = tryFreeze(hostiles, false);
            }
            if (!castThisTick) {
                castThisTick = tryHeal(hostiles, nibblers);
            }
            if (!castThisTick && offTick()) {
                plan.gear = TickPlan.Gear.RANGED;
            } else if (!castThisTick) {
                plan.gear = TickPlan.Gear.RANGED;
                chooseTile(hostiles, nibblers);
                // While nibblers are in freeze reach, keep the attack timer free for the next cast.
                SimMob stray = strayNibbler(nibblers);
                if (stray != null) {
                    prepareShot(stray);
                    plan.attack(stray);
                } else if (!(canFreezeNibblers() && nibblersInReach(nibblers))) {
                    chooseTarget();
                } else {
                    plan.clearTarget();
                }
            }
        }
        finish();
        return plan;
    }

    /** Last, so the prediction sees this tick's final inputs. */
    protected void finish() {
        decision = prayers.decide(s);
        rememberClash();
        plan.overhead = decision.overhead;
        plan.prayerReason = decision.reason;
        plan.fallbackOverhead = fallbackOverhead();
        offensivePrayer();
        tankSwap();
        plan.goal = goal;
    }

    /**
     * One-tick armour swap for a ranged or melee hit that is going to land anyway. Magic is not helped by
     * armour, so a magic hit does not trigger it.
     */
    protected void tankSwap() {
        PrayerPlanner.Decision d = decision;
        if (!build.useTank || d == null) {
            return;
        }
        boolean exposed = !d.coinFlips.isEmpty();
        for (SimMob mob : d.uncovered) {
            List<Style> styles = d.stylesOf(mob);
            if (styles == null || styles.stream().anyMatch(style -> style != Style.MAGIC)) {
                exposed = true;
            }
        }
        if (!exposed) {
            return;
        }
        boolean firing = plan.target != null && s.attackDelay() <= 1;
        plan.tank = true;
        // The shield needs the one-handed weapon; only give up the blowpipe when it is not about to fire.
        if (!firing && plan.spell == null && s.gear().shield()) {
            plan.tankShield = true;
        }
    }

    /**
     * What to show when nothing is predicted to attack: the hardest hitter with line of sight (a meleer
     * only counts next to us), else the hardest magic / ranged hitter alive.
     */
    protected Style fallbackOverhead() {
        Tile here = s.player();
        SimMob seen = null;
        SimMob any = null;
        for (SimMob mob : Threats.hostileMobs(s)) {
            Style style = mob.type.style;
            if (style == null) {
                continue;
            }
            if (los.mobSeesTile(mob, mob.at(), here) && (seen == null || mob.maxHit > seen.maxHit)) {
                seen = mob;
            }
            if (style != Style.MELEE && (any == null || mob.maxHit > any.maxHit)) {
                any = mob;
            }
        }
        if (seen != null) {
            return seen.type.style;
        }
        return any == null ? null : any.type.style;
    }

    /** Not on the Zuk wave: nothing there is harmless enough to spend attack ticks and a gear swap on. */
    protected boolean canHeal() {
        return bloodHeal && wave != Arena.WAVE_ZUK && s.gear().mage() && s.canBlood();
    }

    /**
     * Mobs that cannot get a hit past one overhead between them: a single mob, or several of one style.
     * A meleer frozen out of reach for longer than a cast takes is no threat either and does not count,
     * unless a mager is alive: nothing is kept standing for a mager to revive next to.
     */
    private boolean harmless(List<SimMob> hostiles) {
        if (hostiles.isEmpty()) {
            return false;
        }
        if (hostiles.size() == 1) {
            return true;
        }
        boolean mager = hostiles.stream().anyMatch(m -> m.type == InfernoNpc.MAGER);
        Set<Style> styles = new HashSet<>();
        int active = 0;
        for (SimMob m : hostiles) {
            if (!mager && trapped(m)) {
                continue;
            }
            active++;
            if (m.type.style == null || m.type == InfernoNpc.BLOB) {
                return active == 1 && hostiles.stream().filter(o -> o != m).allMatch(o -> !mager && trapped(o));
            }
            styles.add(m.type.style);
        }
        return styles.size() <= 1;
    }

    /** Ticks of freeze a meleer must have left to count as trapped: one cast and the walk in. */
    private static final int TRAPPED_FREEZE_TICKS = 7;

    /**
     * A meleer frozen where it cannot reach us: it can be healed off, or ignored, for as long as the ice
     * holds. Counted from the tick our next cast can go out, so a short freeze does not start a gear
     * swap that is called off again before the spell is cast.
     */
    protected boolean trapped(SimMob m) {
        int iceLeft = m.frozen - Math.max(0, s.attackDelay() - 1);
        return m.type == InfernoNpc.MELEER && m.age <= 0 && iceLeft >= TRAPPED_FREEZE_TICKS && Los.gap(s.player(), m) >= 2;
    }

    /** Mobs worth casting on. A mager is never kept alive for this: it revives. */
    private List<SimMob> reservoir(List<SimMob> hostiles) {
        return hostiles.stream().filter(m -> m.type != InfernoNpc.MAGER && m.age <= 0 && m.hp > 0).collect(Collectors.toUnmodifiableList());
    }

    protected int missingHp() {
        return s.maxHp() - s.hp();
    }

    /** A blood spell instead of the weapon while what is left of the wave cannot hurt us. */
    protected boolean tryHeal(List<SimMob> hostiles, List<SimMob> nibblers) {
        if (!canHeal() || !nibblers.isEmpty() || missingHp() < HEAL_MARGIN || !harmless(hostiles)) {
            return false;
        }
        Tile here = s.player();
        SimMob target = null;
        for (SimMob m : reservoir(hostiles)) {
            // Most hitpoints first: the weapon finishes the small ones afterwards. At equal hitpoints
            // the one that is trapped, which costs nothing to keep alive.
            if (!los.playerSeesMob(here, m, m.at(), SPELL_RANGE)) {
                continue;
            }
            if (target == null || m.hp > target.hp || (m.hp == target.hp && trapped(m) && !trapped(target))) {
                target = m;
            }
        }
        if (target == null) {
            return false;
        }
        plan.cast(TickPlan.Spell.BLOOD, target);
        plan.task = "Blood healing";
        goal = here;
        return true;
    }

    /** Per-tick bookkeeping shared by every wave. */
    protected void begin(GameState state) {
        s = state;
        los.reset(state);
        plan = new TickPlan();
        build = new BuildProfile(state);
        supplies.begin(state, plan, build);
        if (state.wave() != wave) {
            startWave(state.wave());
        }
        waveTick++;
        hpAtTickStart = state.hp();
        if (state.runEnergy() > 1000) {
            plan.run = true;
        }
    }

    protected void startWave(int newWave) {
        wave = newWave;
        waveTick = 0;
        idleTicks = 0;
        peekMode = false;
        breakingUntil = -1;
        offTickReadyAt = 0;
        specHealIndex = -1;
        clashAt.clear();
    }

    protected List<SimMob> nibblers() {
        List<SimMob> out = new ArrayList<>();
        for (SimMob m : s.mobs()) {
            if (m.type == InfernoNpc.NIBBLER && m.alive() && m.hp > 0) {
                out.add(m);
            }
        }
        return out;
    }

    protected List<SimMob> mobs(InfernoNpc type) {
        List<SimMob> out = new ArrayList<>();
        for (SimMob m : s.mobs()) {
            if (m.type == type && m.alive()) {
                out.add(m);
            }
        }
        return out;
    }

    protected boolean atGoal() {
        return goal == null || s.player().equals(goal);
    }

    protected int doses(Potion potion) {
        return supplies.doses(potion);
    }

    protected boolean drink(Potion potion) {
        return supplies.drink(potion);
    }

    protected void drinkPotions(boolean inCombat) {
        supplies.drinkPotions(inCombat, brewLimit(inCombat));
    }

    /** No brews for comfort while the only mobs left are harmless and there is something to heal from. */
    protected int brewLimit(boolean inCombat) {
        if (canHeal() && inCombat && wave < Arena.WAVE_JAD) {
            List<SimMob> hostiles = Threats.hostileMobs(s);
            if (nibblers().isEmpty() && harmless(hostiles) && !reservoir(hostiles).isEmpty()) {
                return SAFE_BREW_AT;
            }
        }
        return Integer.MAX_VALUE;
    }

    /** Wait where the nibbler spawn is in spell range, as close to the home tile as possible. */
    protected Tile rushTile() {
        Tile from = los.isWalkable(HOME) ? HOME : s.player();
        Tile best = null;
        for (Tile t : los.candidateTiles(HOME, 4, 4)) {
            if (t.chebyshev(NIBBLER_SPAWN) <= SPELL_RANGE - 1 && los.playerSeesMob(t, 1, NIBBLER_SPAWN, SPELL_RANGE)) {
                if (best == null || t.chebyshev(from) < best.chebyshev(from)) {
                    best = t;
                }
            }
        }
        return best != null ? best : from;
    }

    protected boolean canFreezeNibblers() {
        return s.canFreeze() && s.gear().mage();
    }

    protected void betweenWaves() {
        boolean rush = canFreezeNibblers();
        if (rush) {
            plan.gear = TickPlan.Gear.MAGE; // ready to freeze the moment the next wave spawns
        }
        Tile tile = rush ? rushTile() : (los.isWalkable(HOME) ? HOME : s.player());
        goal = tile;
        walkTo(tile);
        plan.task = "Waiting for wave";
    }

    protected void walkTo(Tile tile) {
        if (!s.player().equals(tile)) {
            plan.move(tile);
        }
    }

    private int nibblersNear(SimMob a, List<SimMob> nibblers) {
        int n = 0;
        for (SimMob b : nibblers) {
            if (Math.abs(a.x - b.x) <= 1 && Math.abs(a.y - b.y) <= 1) {
                n++;
            }
        }
        return n;
    }

    private Set<Style> stylesNextTick() {
        Set<Style> styles = new HashSet<>();
        for (Threats.Threat t : prayers.decide(s).threats) {
            if (t.kind == Threats.Kind.ATTACK) {
                styles.addAll(t.styles);
            }
        }
        return styles;
    }

    /** Freeze the nibbler with the most nibblers around it. Skipped when two styles are due next tick. */
    protected boolean tryBarrage(List<SimMob> nibblers) {
        Tile here = s.player();
        if (!canFreezeNibblers() || s.attackDelay() > 1 || (!atGoal() && waveTick > 1)) {
            return false;
        }
        List<SimMob> visible = new ArrayList<>();
        for (SimMob nib : nibblers) {
            if (!los.playerSeesMob(here, nib, nib.at(), SPELL_RANGE)) {
                continue;
            }
            // Still visible after its next step? Otherwise the cast would drag us after it.
            if (nib.stunned > 0 || nib.frozen > 1 || nib.attackDelay > 0 || nib.aggroTile == null) {
                visible.add(nib);
                continue;
            }
            Tile next = los.nextMobStep(nib, nib.at(), nib.aggroTile);
            if (next != null && los.playerSeesMob(here, nib, next, SPELL_RANGE)) {
                visible.add(nib);
            }
        }
        if (visible.isEmpty()) {
            return false;
        }
        // Loose nibblers first: frozen ones are going nowhere.
        List<SimMob> loose = visible.stream().filter(n -> n.frozen <= 1).collect(Collectors.toUnmodifiableList());
        List<SimMob> pool = loose.isEmpty() ? visible : loose;
        if (stylesNextTick().size() > 1) {
            return false;
        }
        SimMob target = pool.get(0);
        for (SimMob b : pool) {
            if (nibblersNear(b, nibblers) > nibblersNear(target, nibblers)) {
                target = b;
            }
        }
        // A lone nibbler within blowpipe reach is quicker to dart than to freeze.
        if (nibblersNear(target, nibblers) <= 1 && blowpipeNibbler(nibblers) != null) {
            return false;
        }
        plan.cast(TickPlan.Spell.FREEZE, target);
        plan.task = "Freezing nibblers";
        return true;
    }

    /** Where a mob that is not standing still is heading. */
    private Tile huntedTile(SimMob mob) {
        return mob.onPlayer ? s.player() : mob.aggroTile;
    }

    /** Can {@code target} be darted from here without the client walking us after it? */
    protected boolean blowpipeReach(SimMob target, Tile at) {
        if (!build.useBlowpipe) {
            return false;
        }
        Tile here = s.player();
        if (!los.playerSeesMob(here, target, at, BLOWPIPE_RANGE)) {
            return false;
        }
        Tile hunted = huntedTile(target);
        boolean staysPut = target.frozen > 0 || target.stunned > 0 || hunted == null || los.mobSeesTile(target, at, hunted);
        if (staysPut) {
            return true;
        }
        Tile next = los.nextMobStep(target, at, hunted);
        return next != null && los.playerSeesMob(here, target, next, BLOWPIPE_RANGE);
    }

    protected boolean blowpipeReach(SimMob target) {
        return blowpipeReach(target, target.at());
    }

    /** A nibbler worth darting: no freeze-sized cluster anywhere, and one of them within blowpipe reach. */
    protected SimMob blowpipeNibbler(List<SimMob> nibblers) {
        if (!build.useBlowpipe || nibblers.isEmpty() || !atGoal()) {
            return null;
        }
        Tile here = s.player();
        for (SimMob a : nibblers) {
            if (nibblersNear(a, nibblers) > 1) {
                return null;
            }
        }
        SimMob best = null;
        for (SimMob n : nibblers) {
            if (blowpipeReach(n) && los.playerSeesMob(here, n, nibblerDestination(n), BLOWPIPE_RANGE)) {
                if (best == null || n.hp < best.hp) {
                    best = n;
                }
            }
        }
        return best;
    }

    /** The nibbler to shoot this tick: the blowpipe pick, or any in weapon reach when no freeze can be cast. */
    protected SimMob strayNibbler(List<SimMob> nibblers) {
        SimMob dart = blowpipeNibbler(nibblers);
        if (dart != null || canFreezeNibblers() || nibblers.isEmpty() || !atGoal()) {
            return dart;
        }
        Tile here = s.player();
        SimMob best = null;
        for (SimMob n : nibblers) {
            if (los.playerSeesMob(here, n, n.at(), s.gear().rangedReach()) && (best == null || Los.gap(here, n) < Los.gap(here, best))) {
                best = n;
            }
        }
        return best;
    }

    /** Last step before attacking: pick the weapon and ammunition for this shot. */
    protected void prepareShot(SimMob target) {
        if (s.gear().blowpipe() && blowpipeReach(target)) {
            plan.blowpipe = true;
            // Healing: armed as soon as the blowpipe is in hand, so the next dart is the special.
            if (specHealWanted() ? specHealTarget(target) : (wantsSpecial() && s.attackDelay() <= 1)) {
                plan.special = true;
            }
            return;
        }
        chooseBolts(target);
    }

    /** Hitpoints a special must be able to take off its target for the heal to be worth 50% energy. */
    protected static final int SPEC_MIN_TARGET_HP = 15;
    /** Ticks a special is given to go off once lined up (swap, cooldown, the dart itself). */
    protected static final int SPEC_COMMIT_TICKS = 6;
    /** Ticks in a row a special may be lined up without the energy dropping before it is given a rest. */
    protected static final int SPEC_STALL_TICKS = 15;
    protected static final int SPEC_BACKOFF_TICKS = 100;

    /** The blowpipe special is charged, allowed, and there is enough missing to soak up the heal. */
    protected boolean specHealWanted() {
        return specHeal && s.gear().blowpipe() && build.useBlowpipe && s.tick() >= specBlockedUntil
                && s.specialEnergy() >= 50 && s.maxHp() - s.hp() >= specHealMissing;
    }

    /**
     * Worth a special: anything with enough hitpoints left (the heal is half the damage). On the boss
     * waves it only rides on a shot that was being taken anyway.
     */
    protected boolean specHealTarget(SimMob m) {
        if (m == null || !m.alive() || m.hp < SPEC_MIN_TARGET_HP || m.age > 0) {
            return false;
        }
        return m.type != InfernoNpc.NIBBLER && m.type != InfernoNpc.ZUK && m.type != InfernoNpc.SHIELD && m.type != InfernoNpc.PILLAR;
    }

    /**
     * The monster to dart with the special instead of the usual target, or null. Kept for a few ticks:
     * the blowpipe has to come out before the special can be armed.
     */
    protected SimMob specHealPick(List<SimMob> shootable) {
        int now = s.tick();
        if (s.specialEnergy() < 50) {
            specStall = 0; // spent (or not charged): nothing is stuck
        }
        if (!specHealWanted()) {
            specHealIndex = -1;
            return null;
        }
        SimMob best = null;
        for (SimMob m : shootable) {
            if (!specHealTarget(m) || !blowpipeReach(m)) {
                continue;
            }
            if (m.index == specHealIndex && now <= specHealUntil) {
                best = m; // already lining this one up
                break;
            }
            if (best == null || m.hp > best.hp) {
                best = m;
            }
        }
        if (best == null) {
            specHealIndex = -1;
            return null;
        }
        if (best.index != specHealIndex || now > specHealUntil) {
            specHealIndex = best.index;
            specHealUntil = now + SPEC_COMMIT_TICKS;
        }
        // Lined up tick after tick and the energy never drops: the client is not taking it. Back off.
        if (++specStall > SPEC_STALL_TICKS) {
            specStall = 0;
            specBlockedUntil = now + SPEC_BACKOFF_TICKS;
            specHealIndex = -1;
            return null;
        }
        return best;
    }

    /** Blowpipe special with the healing option off: only when short of brews and the heal is not wasted. */
    protected boolean wantsSpecial() {
        int energy = s.specialEnergy();
        if (energy < 50) {
            return false;
        }
        int missing = s.maxHp() - hpAtTickStart;
        if (missing < 20) {
            return false; // the heal would be partly wasted
        }
        return doses(Potion.BREW) < Supplies.BREW_RESERVE;
    }

    /** Ruby bolts above the threshold, diamond below it (no self-damage). */
    protected void chooseBolts(SimMob target) {
        if (!s.gear().bolts() || plan.blowpipe) {
            return;
        }
        double fraction = (double) target.hp / Math.max(1, target.maxHp);
        // A ruby proc takes 20% of the target's hitpoints (capped at 100) and 10% of ours.
        boolean affordable = !build.economy || (target.maxHp >= RUBY_MIN_HP && doses(Potion.BREW) >= Supplies.BREW_RESERVE);
        plan.bolts = fraction < DIAMOND_BELOW || !affordable ? TickPlan.Bolts.DIAMOND : TickPlan.Bolts.RUBY;
    }

    protected int gapTo(SimMob mob) {
        return Los.gap(s.player(), mob);
    }

    protected boolean breaking() {
        return waveTick <= breakingUntil;
    }

    protected static boolean isCaster(SimMob mob) {
        return mob.type.style == Style.MAGIC || mob.type.style == Style.RANGE;
    }

    /**
     * A mager and a ranger walking in step behind a pillar gain line of sight on the same tick from every
     * tile. The way out is to pin one with a freeze, after a long spell without an attack of our own.
     */
    protected void updateStackBreak(List<SimMob> hostiles) {
        List<SimMob> casters = hostiles.stream().filter(WaveSolver::isCaster).collect(Collectors.toUnmodifiableList());
        Set<Style> styles = new HashSet<>();
        casters.forEach(m -> styles.add(m.type.style));
        if (!build.freeze || styles.size() <= 1 || casters.stream().anyMatch(m -> m.frozen > 2)) {
            breakingUntil = -1;
            return;
        }
        if (!breaking() && s.attackDelay() <= -STARVED_TICKS) {
            breakingUntil = waveTick + 14;
        }
    }

    /**
     * Freeze a meleer or blob before it gets into melee range. A frozen mob with line of sight still
     * attacks, and a meleer digs after 38-50 ticks even while frozen.
     */
    protected boolean tryFreeze(List<SimMob> hostiles, boolean urgentOnly) {
        Tile here = s.player();
        if (s.attackDelay() > 1 || (!atGoal() && waveTick > 1)) {
            return false;
        }
        List<SimMob> candidates = new ArrayList<>();
        for (SimMob mob : hostiles) {
            boolean stackMember = breaking() && !urgentOnly && isCaster(mob);
            if (mob.type != InfernoNpc.MELEER && mob.type != InfernoNpc.BLOB && !stackMember) {
                continue;
            }
            if (mob.frozen > 1 || mob.freezeImmune || mob.age > 0 || mob.hp <= 0 || mob.digTime > 0) {
                continue;
            }
            if (!los.playerSeesMob(here, mob, mob.at(), SPELL_RANGE)) {
                continue;
            }
            if (stackMember) {
                candidates.add(mob);
                continue;
            }
            boolean sees = los.mobSeesTile(mob, mob.at(), here);
            if (mob.type == InfernoNpc.BLOB) {
                if (!sees && !urgentOnly) {
                    candidates.add(mob); // walking in; one that already sees us stays put
                }
                continue;
            }
            if (!sees && (!urgentOnly || gapTo(mob) <= 4)) {
                candidates.add(mob);
            }
        }
        if (candidates.isEmpty() || stylesNextTick().size() > 1) {
            return false;
        }
        SimMob target = candidates.get(0);
        for (SimMob b : candidates) {
            if (freezeRank(b) < freezeRank(target)) {
                target = b;
            }
        }
        plan.cast(TickPlan.Spell.FREEZE, target);
        plan.task = "Freezing " + target.type.label;
        return true;
    }

    private int freezeRank(SimMob mob) {
        int order = FREEZE_ORDER.indexOf(mob.type);
        return (order < 0 ? FREEZE_ORDER.size() : order) * 100 + gapTo(mob);
    }

    /** Where a walking nibbler will end up: the tile it stops on next to its pillar. */
    protected Tile nibblerDestination(SimMob nib) {
        if (nib.frozen > 1 || nib.attackDelay > 0 || nib.aggroTile == null) {
            return nib.at();
        }
        Tile at = nib.at();
        for (int i = 0; i < 30; i++) {
            Tile next = los.nextMobStep(nib, at, nib.aggroTile);
            if (next == null || next.equals(at)) {
                break;
            }
            at = next;
        }
        return at;
    }

    protected boolean nibblersInReach(List<SimMob> nibblers) {
        Tile here = s.player();
        if (!atGoal()) {
            return false;
        }
        for (SimMob nib : nibblers) {
            if (los.playerSeesMob(here, nib, nib.at(), SPELL_RANGE)) {
                return true;
            }
        }
        return false;
    }

    /** Price of going to {@code tile} and standing there, from a projection of the next ticks. Lower is better. */
    protected double cost(Tile tile, Los.PathTree tree, Threats.ProjectionInput input, List<SimMob> nibblers) {
        List<Tile> path = los.projectPlayerPath(tree, s.player(), tile, s.running(), 14);
        if (path == null) {
            return Double.POSITIVE_INFINITY;
        }
        int travel = path.size() - 1;
        // Same window for every candidate. During a stack break only the step-out itself is priced.
        int horizon = breaking() ? travel + 2 : Math.max(HORIZON, travel + 6);
        Los.Projection projection = los.projectMobs(input.mobs(), path, horizon, input.corpses());

        // Moving is not free: every tick spent walking is a tick not attacking.
        double cost = travel * 3 + (travel > 0 ? 25 : 0);
        cost += damageCost(projection);
        if (projection.under) {
            cost += 1500;
        }
        if (!tile.equals(s.player()) && underAMob(tile, input)) {
            cost += UNDER_DESTINATION_COST;
        }
        cost += targetCost(tile, projection, nibblers);
        return cost;
    }

    private static boolean underAMob(Tile tile, Threats.ProjectionInput input) {
        for (Los.ProjMob m : input.mobs()) {
            if (m.spawnIn <= 0 && Los.isUnder(m.size, m.at, tile)) {
                return true;
            }
        }
        return false;
    }

    /** What the projected attacks cost: one overhead covers one style, everything else on that tick gets through. */
    private double damageCost(Los.Projection projection) {
        double cost = 0;
        Map<Integer, Map<Los.ProjStyle, Integer>> byTick = new HashMap<>();
        Set<Integer> attackers = new HashSet<>();
        for (Los.ProjAttack a : projection.attacks) {
            cost += build.infinitePrayer ? 0 : 3;
            attackers.add(a.index());
            if (a.coinFlip()) {
                cost += a.maxHit() * 4 * build.hitWeight;
            } else if (a.style() != Los.ProjStyle.BLOB) { // a blob's style follows the overhead it scanned
                byTick.computeIfAbsent(a.tick(), k -> new HashMap<>()).merge(a.style(), a.maxHit(), Integer::sum);
            }
        }
        for (Map<Los.ProjStyle, Integer> styles : byTick.values()) {
            int sum = 0;
            int max = 0;
            for (int hit : styles.values()) {
                sum += hit;
                max = Math.max(max, hit);
            }
            cost += (sum - max) * 8 * build.hitWeight;
        }
        // Prefer tiles where the pillar leaves one attacker at a time.
        cost += Math.max(0, attackers.size() - 1) * build.isolationWeight;
        return cost;
    }

    /** What standing on {@code tile} costs in targets: an unreachable mager, nibblers out of reach, nothing to shoot. */
    private double targetCost(Tile tile, Los.Projection projection, List<SimMob> nibblers) {
        int range = s.gear().rangedReach();
        double cost = 0;
        // A mager that attacks us from where we cannot shoot back can revive whatever we kill.
        boolean magerAttacks = projection.attacks.stream().anyMatch(a -> projection.last.get(a.index()).type == InfernoNpc.MAGER);
        boolean magerInReach = projection.last.stream()
                .anyMatch(m -> m.type == InfernoNpc.MAGER && los.playerSeesMob(tile, m.size, m.at, range));
        if (magerAttacks && !magerInReach) {
            cost += 200;
        }

        boolean hostileTarget = false;
        for (Los.ProjMob m : projection.last) {
            int reach = breaking() && (m.style == Los.ProjStyle.MAGIC || m.style == Los.ProjStyle.RANGE) ? SPELL_RANGE : range;
            if (m.spawnIn <= 0 && los.playerSeesMob(tile, m.size, m.at, reach)) {
                hostileTarget = true;
                break;
            }
        }
        // Loose nibblers are the ones eating a pillar (or about to); frozen ones can wait.
        List<SimMob> looseNibblers = nibblers.stream().filter(n -> n.frozen <= 1).collect(Collectors.toUnmodifiableList());
        List<SimMob> wanted = looseNibblers.isEmpty() ? nibblers : looseNibblers;
        // Without a freeze to cast, a nibbler is only a target where the weapon reaches it: counting the
        // spell's ten tiles there parks us where nothing can be shot.
        int nibblerReach = canFreezeNibblers() ? SPELL_RANGE : range;
        boolean nibblerTarget = wanted.stream().anyMatch(n -> los.playerSeesMob(tile, n, nibblerDestination(n), nibblerReach));
        if (!nibblers.isEmpty() && !nibblerTarget) {
            cost += 400;
            // Long waves give thawed nibblers time to finish a pillar.
            if (build.lowDps && !looseNibblers.isEmpty()) {
                cost += (255 - lowestPillarHp()) * 4;
            }
        }
        if (!projection.last.isEmpty() && !hostileTarget) {
            cost += nibblerTarget ? 150 : 500 + idleTicks * 40;
            // Nothing in reach from anywhere nearby: at least close the distance.
            int gap = Integer.MAX_VALUE;
            for (Los.ProjMob m : projection.last) {
                gap = Math.min(gap, Math.max(Math.abs(m.at.x() - tile.x()), Math.abs(m.at.y() - tile.y())));
            }
            cost += Math.max(0, gap - range) * 6;
        }
        return cost;
    }

    protected int lowestPillarHp() {
        int lowest = 255;
        for (GameState.Pillar p : s.pillars()) {
            lowest = Math.min(lowest, p.hp());
        }
        return lowest;
    }

    protected void chooseTile(List<SimMob> hostiles, List<SimMob> nibblers) {
        Tile here = s.player();
        Threats.ProjectionInput input = threats.projectionInput(s);
        Los.PathTree tree = los.new PathTree(here);
        Tile current = goal != null ? goal : here;
        double currentCost = cost(current, tree, input, nibblers);
        Tile best = current;
        double bestCost = currentCost;
        for (Tile tile : los.candidateTiles(here, 3, 3)) {
            double c = cost(tile, tree, input, nibblers);
            if (c < bestCost) {
                best = tile;
                bestCost = c;
            }
        }
        // Only relocate for a clear improvement; after arriving, stay a few ticks unless it is dangerous.
        boolean atGoalNow = goal != null && here.equals(goal);
        dwell = atGoalNow ? dwell + 1 : 0;
        // Stuck peeking in and out without ever attacking: use the safe ticks between clashes to shoot.
        if (s.attackDelay() <= -STARVED_TICKS) {
            peekMode = true; // stays on for the rest of the wave
        }
        boolean useTheGap = peekMode && atGoalNow && ticksToNextClash(here, input) > 2 && hasShot(here);
        boolean settling = useTheGap || (atGoalNow && dwell < 4 && currentCost < 300);
        if (Double.isInfinite(currentCost) || (!settling && bestCost < currentCost - 40)) {
            goal = best;
        } else if (goal == null) {
            goal = here;
        }
        walkTo(goal);
        plan.task = "Fighting wave " + wave;
    }

    /** Ticks until the next avoidable clash (two styles on one tick) if we stay on {@code tile}. */
    protected int ticksToNextClash(Tile tile, Threats.ProjectionInput input) {
        Los.Projection projection = los.projectMobs(input.mobs(), List.of(tile), 8, input.corpses());
        Map<Integer, Set<Los.ProjStyle>> styles = new HashMap<>();
        for (Los.ProjAttack a : projection.attacks) {
            if (a.style() != Los.ProjStyle.BLOB) {
                styles.computeIfAbsent(a.tick(), k -> new HashSet<>()).add(a.style());
            }
        }
        // A clash on the very next tick is already locked in, so it is no reason to leave.
        int first = Integer.MAX_VALUE;
        for (Map.Entry<Integer, Set<Los.ProjStyle>> e : styles.entrySet()) {
            if (e.getValue().size() > 1 && e.getKey() > 1 && e.getKey() < first) {
                first = e.getKey();
            }
        }
        return first;
    }

    protected boolean hasShot(Tile tile) {
        int range = s.gear().rangedReach();
        for (SimMob m : Threats.hostileMobs(s)) {
            if (m.hp > 0 && los.playerSeesMob(tile, m, m.at(), range)) {
                return true;
            }
        }
        return false;
    }

    private static boolean heavy(InfernoNpc type) {
        return type == InfernoNpc.MELEER || type == InfernoNpc.RANGER || type == InfernoNpc.MAGER;
    }

    /**
     * Price of a short path against the heavy hitters only: 100 per tick on which two attack with
     * different styles, 60 per coin-flip attack, one per attack. Tick 1 is already decided.
     */
    private int stackScore(Threats.ProjectionInput input, List<Tile> path) {
        Los.Projection projection = los.projectMobs(input.mobs(), path, OFF_TICK_HORIZON, input.corpses());
        Map<Integer, Set<Los.ProjStyle>> styles = new HashMap<>();
        int score = 0;
        for (Los.ProjAttack a : projection.attacks) {
            Los.ProjMob mob = projection.last.get(a.index());
            boolean blob = mob.type == InfernoNpc.BLOB;
            if (!heavy(mob.type) && !blob) {
                continue;
            }
            if (!blob) {
                score++;
            }
            if (a.coinFlip()) {
                score += blob ? 0 : 60;
            } else if (a.tick() > 1) {
                styles.computeIfAbsent(a.tick(), k -> new HashSet<>()).add(a.style());
            }
        }
        for (Set<Los.ProjStyle> set : styles.values()) {
            // A blob copies whatever magic or ranged style shares its tick, so it only stacks with a melee attack.
            boolean blobAndMelee = set.contains(Los.ProjStyle.BLOB) && set.contains(Los.ProjStyle.MELEE);
            Set<Los.ProjStyle> others = new HashSet<>(set);
            others.remove(Los.ProjStyle.BLOB);
            if (others.size() > 1 || blobAndMelee) {
                score += 100;
            }
        }
        return score;
    }

    /**
     * Two heavy hitters due on the same tick keep colliding every cycle (same 4-tick speed). Step off for
     * one tick and come straight back: behind a pillar, out of the meleer's reach, or (last choice) under
     * the meleer. Returns true when this tick is spent on the step.
     */
    protected boolean offTick() {
        if (!offTicking || goal == null || !atGoal() || waveTick < offTickReadyAt) {
            return false;
        }
        Tile here = s.player();
        Threats.ProjectionInput input = threats.projectionInput(s);
        long heavies = input.mobs().stream().filter(m -> heavy(m.type) || m.type == InfernoNpc.BLOB).count();
        if (heavies < 2) {
            return false;
        }
        int stay = stackScore(input, List.of(here));
        if (stay < 100) {
            return false; // no same-tick stack ahead
        }
        Los.PathTree tree = los.new PathTree(here);
        int pace = s.running() && s.runEnergy() > 300 ? 2 : 1;
        Tile best = null;
        int bestScore = stay;
        int bestRank = Integer.MAX_VALUE;
        for (int dx = -pace; dx <= pace; dx++) {
            for (int dy = -pace; dy <= pace; dy++) {
                Tile tile = here.plus(dx, dy);
                if (tile.equals(here) || !los.isWalkable(tile)) {
                    continue;
                }
                List<Tile> route = tree.route(tile);
                int rank = offTickRank(input, tile);
                if (route == null || route.size() > pace || rank < 0) {
                    continue;
                }
                int score = stackScore(input, List.of(here, tile, here));
                if (score < bestScore || (score == bestScore && best != null && rank < bestRank)) {
                    best = tile;
                    bestScore = score;
                    bestRank = rank;
                }
            }
        }
        // Only worth a tick away from the weapon if it removes at least one collision.
        if (best == null || bestScore > stay - 100) {
            return false;
        }
        offTickReadyAt = waveTick + 6;
        plan.move(best);
        plan.task = "Off-ticking a stack";
        return true;
    }

    /**
     * How good a tile is to step off to, lower is better: a short step before a long one, a plain step
     * before one under the meleer. -1 = not usable (under another mob, or in a melee ring that rolls a coin).
     */
    private int offTickRank(Threats.ProjectionInput input, Tile tile) {
        boolean underMeleer = false;
        for (Los.ProjMob m : input.mobs()) {
            if (m.spawnIn > 0) {
                continue;
            }
            if (Los.isUnder(m.size, m.at, tile)) {
                if (m.type != InfernoNpc.MELEER) {
                    return -1;
                }
                underMeleer = true;
            } else if (m.mixesMelee && Los.inMeleeRing(m.size, m.at, tile)) {
                return -1;
            }
        }
        return (underMeleer ? 10 : 0) + tile.chebyshev(s.player());
    }

    protected void chooseTarget() {
        Tile here = s.player();
        if (!atGoal()) {
            idleTicks = 0;
            return; // still walking
        }
        int range = s.gear().rangedReach();
        List<SimMob> shootable = new ArrayList<>();
        for (SimMob mob : s.mobs()) {
            if (!mob.alive() || mob.age > 0 || !mob.type.handled() || mob.hp <= 0) {
                continue;
            }
            // Only what we can see now and after its next step: attacking without line of sight drags us.
            if (!los.playerSeesMob(here, mob, mob.at(), range)) {
                continue;
            }
            if (mob.frozen > 0 || !mob.onPlayer || los.mobSeesTile(mob, mob.at(), here)) {
                shootable.add(mob);
                continue;
            }
            Tile next = los.nextMobStep(mob, mob.at(), here);
            if (next != null && los.playerSeesMob(here, mob, next, range)) {
                shootable.add(mob);
            }
        }
        // Revive prevention: a mager that sees us and cannot be shot can revive what we kill.
        boolean unreachable = false;
        for (SimMob m : Threats.hostileMobs(s)) {
            if (m.type == InfernoNpc.MAGER && m.hp > 0 && los.mobSeesTile(m, m.at(), here) && !shootable.contains(m)) {
                unreachable = true;
            }
        }
        // Dropped after a while so it can never stall a wave.
        if (unreachable && idleTicks < 25) {
            shootable.removeIf(m -> m.type.revivable() && m.type != InfernoNpc.MAGER);
        }
        if (shootable.isEmpty()) {
            idleTicks++;
            plan.clearTarget();
            return;
        }
        idleTicks = 0;
        SimMob target = shootable.get(0);
        for (SimMob b : shootable) {
            if (targetRank(b) < targetRank(target)) {
                target = b;
            }
        }
        SimMob heal = specHealPick(shootable);
        if (heal != null) {
            target = heal;
        }
        prepareShot(target);
        plan.attack(target);
        if (heal != null && plan.special) {
            plan.task = "Blowpipe special (heal)";
        }
    }

    /** NPC index to the last tick it took part in a clash one overhead could not cover. */
    protected final Map<Integer, Integer> clashAt = new HashMap<>();
    /** One full blob cycle and a bit: a locked clash repeats every 6 or 12 ticks. */
    protected static final int CLASH_MEMORY = 14;

    /** A same-tick clash tends to repeat for as long as its members live; remember them so the cheapest can die first. */
    protected void rememberClash() {
        if (decision == null || decision.uncovered.isEmpty()) {
            return;
        }
        // Only certain attacks that really differ in style: a blob of unknown phase may attack on any tick.
        Set<Style> styles = new HashSet<>();
        for (Threats.Threat t : decision.threats) {
            if (t.kind == Threats.Kind.ATTACK && t.weight >= 0.99 && t.styles.size() == 1) {
                styles.add(t.styles.get(0));
            }
        }
        if (styles.size() < 2) {
            return;
        }
        for (Threats.Threat t : decision.threats) {
            if (t.kind == Threats.Kind.ATTACK && t.weight >= 0.99) {
                clashAt.put(t.mob.index, s.tick());
            }
        }
    }

    protected boolean inRecentClash(SimMob mob) {
        Integer at = clashAt.get(mob.index);
        return at != null && s.tick() - at <= CLASH_MEMORY;
    }

    private int targetRank(SimMob mob) {
        int i = TARGET_PRIORITY.indexOf(mob.type);
        // Not the blob (its death is three more attackers) and not a mager (already first in line).
        if (mob.type != InfernoNpc.BLOB && mob.type != InfernoNpc.MAGER && inRecentClash(mob)) {
            return -100_000 + mob.hp;
        }
        // A frozen meleer digs to us once it has not attacked for long enough.
        if (build.freeze && mob.type == InfernoNpc.MELEER && mob.attackDelay <= DIG_SOON) {
            return mob.hp;
        }
        return (i < 0 ? 99 : i) * 1000 + mob.hp;
    }

    /** Offensive prayer only on the tick our own attack fires. */
    protected void offensivePrayer() {
        boolean fires = plan.target != null && s.attackDelay() - 1 <= 0 && s.prayer() > 0;
        plan.offensiveTier = fires ? offensiveTier() : 0;
        plan.offensiveMagic = plan.spell != null;
    }

    /** Prayer points still in hand: the bar plus what the remaining restore doses will give. */
    protected int prayerReserve() {
        return s.prayer() + supplies.restoreDose() * doses(Potion.RESTORE);
    }

    private static double overheadPoints(int w) {
        return w <= 20 ? 2 : w <= 40 ? 4.8 : w <= 55 ? 7.4 : w <= 66 ? 10 : w == 67 ? 6 : w == 68 ? 24 : 30;
    }

    private static double rigourPoints(int w) {
        return w <= 20 ? 4 : w <= 40 ? 7.8 : w <= 55 ? 13 : w <= 66 ? 16.5 : w == 67 ? 18 : w == 68 ? 56 : 84;
    }

    /** Finite prayer: set aside what the overheads still need, then Rigour if the rest covers it, Eagle Eye for half. */
    protected int offensiveTier() {
        if (!build.prayerBudget) {
            return 2;
        }
        double overheads = 0;
        double rigour = 0;
        for (int w = Math.max(1, wave); w <= Arena.WAVE_ZUK; w++) {
            overheads += overheadPoints(w);
            rigour += rigourPoints(w);
        }
        double surplus = prayerReserve() - (overheads * 1.5 + PRAYER_FLOOR);
        if (surplus >= rigour) {
            return 2;
        }
        return surplus >= rigour / 2 ? 1 : 0;
    }
}
