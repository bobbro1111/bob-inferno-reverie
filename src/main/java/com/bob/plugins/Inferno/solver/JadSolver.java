package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.state.GameState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.function.Predicate;

/** Waves 67-68: Jad and triple Jad. Its Jad logic is reused on the Zuk wave, where a Jad is summoned. */
public class JadSolver extends WaveSolver {

    /** Brew threshold while Jad's healers can be healed from with a blood spell. */
    private static final int JAD_BREW_AT = 45;
    /** Blood casts on Jad's healers before checking that they pay: this many, this much net gain, else this long off. */
    private static final int BLOOD_TRIES = 4;
    private static final int BLOOD_MIN_GAIN = 8;
    private static final int BLOOD_PAUSE_TICKS = 150;
    /**
     * Where wave 68 is waited for. The three Jads open three ticks apart, but the one walking in from the
     * south only attacks once it is within reach: from row 19 it is there before its turn, from row 16
     * it arrives three ticks late and lands on the next Jad's tick.
     */
    private static final Tile TRIPLE_JAD_START = new Tile(24, 19);
    /** Jad attacks from this far, counted from its south-west tile (footprint gap 11): where it stopped walking in every run. */
    private static final int JAD_REACH = 15;
    private static final int JAD_REACH_GAP = 11;
    /** Ticks a synced Jad is kept out of reach, in order of preference: one off either way still leaves no shared tick. */
    private static final int[] SPLIT_TICKS = {2, 3, 4, 5, 1};

    /** This tick's target is out of weapon reach and is tagged with a spell instead. */
    protected SimMob barrageTag;
    protected int focusIndex = -1;
    private int bloodCasts;
    private int bloodHpBefore;
    private int lastBloodTick = -10;
    private int bloodPausedUntil;
    /** Wave 67: its Jad has been seen, so an arena without one means wave 68 is next. */
    private boolean jadSeen;
    /** The Jad being moved off another Jad's tick, the tick its next attack was due, and for how long it is held off. */
    private int splitIndex = -1;
    private int splitDueTick;
    private int splitTicks;
    private int splitRetryTick;
    /** Where the split was started from, walked back to once it is done. */
    private Tile splitFrom;
    private boolean splitReturning;

    @Override
    public TickPlan act(GameState state) {
        if (state.wave() != Arena.WAVE_JAD && state.wave() != Arena.WAVE_TRIPLE_JAD) {
            return super.act(state);
        }
        beginBossTick(state);
        if (waitForTripleJad()) {
            plan.task = "Waiting for triple Jad";
        } else if (splitSyncedJads()) {
            plan.task = "Triple Jad: splitting two Jads off one tick";
        } else {
            SimMob target = jadWaveTarget();
            if (!jadWaveReposition(target)) {
                shoot(target);
            }
            plan.task = wave == Arena.WAVE_TRIPLE_JAD ? "Triple Jad" : "Jad";
        }
        return finishBossTick();
    }

    /** Supplies and the clean slate every boss tick starts from. */
    protected void beginBossTick(GameState state) {
        begin(state);
        // One unprotected Jad hit is up to 113: keep a bigger margin while there are doses to spare.
        boolean spare = !build.economy || doses(Potion.BREW) > 12;
        if (spare) {
            supplies.brewAtHp = Math.max(supplies.brewAtHp, 75);
        }
        drinkPotions(true);
        overheal(wave);

        plan.gear = TickPlan.Gear.RANGED;
        goal = null;
        castThisTick = false;
    }

    protected TickPlan finishBossTick() {
        bossPrayer();
        offensivePrayer();
        tankSwap();
        plan.goal = plan.moveTo;
        return plan;
    }

    @Override
    protected void startWave(int newWave) {
        super.startWave(newWave);
        focusIndex = -1;
        bloodCasts = 0;
        bloodPausedUntil = 0;
        jadSeen = false;
        splitIndex = -1;
        splitRetryTick = 0;
        splitReturning = false;
    }

    /** Wave 67 is over: walk to the tile wave 68 is started from. */
    private boolean waitForTripleJad() {
        if (wave != Arena.WAVE_JAD) {
            return false;
        }
        if (!mobs(InfernoNpc.JAD).isEmpty()) {
            jadSeen = true;
            return false;
        }
        if (!jadSeen || !mobs(InfernoNpc.JAD_HEALER).isEmpty() || !los.isWalkable(TRIPLE_JAD_START)) {
            return false;
        }
        walkTo(TRIPLE_JAD_START);
        return true;
    }

    /**
     * Two Jads that attack on the same tick are checked on the same tick, and one overhead covers both
     * only when their styles happen to match. A Jad out of reach when its attack is due walks instead and
     * attacks once it is back in reach, so stepping away from one of the two for a few ticks moves it
     * onto a tick of its own. Returns true while this tick is spent on that.
     */
    private boolean splitSyncedJads() {
        if (wave != Arena.WAVE_TRIPLE_JAD) {
            return false;
        }
        Tile here = s.player();
        SimMob jad = splitJad();
        if (jad == null) {
            splitIndex = -1;
            if (splitReturning) {
                splitReturning = false;
                if (!here.equals(splitFrom) && mobs(InfernoNpc.JAD).stream().noneMatch(j -> gapFrom(splitFrom, j) < 2)) {
                    plan.move(splitFrom);
                    return true;
                }
            }
            if (!startSplit()) {
                return false;
            }
            jad = splitJad();
        }
        int landing = s.tick() + 1;
        if (landing > splitDueTick + splitTicks - 2) {
            // Far enough: stand still so it is in reach again, and shoot.
            splitIndex = -1;
            splitReturning = true;
            shoot(jadWaveTarget());
            return true;
        }
        if (landing < splitDueTick - 1 && splitDueTick - 1 - landing > stepsToEdge(here, jad.at())) {
            return false; // not yet: play on
        }
        Tile step = splitStep(here, jad, jad.at(), landing);
        if (step == null) {
            splitIndex = -1;
            splitRetryTick = splitDueTick + 1;
            return false;
        }
        if (step.equals(here)) {
            shoot(jadWaveTarget());
        } else {
            plan.move(step);
        }
        return true;
    }

    private SimMob splitJad() {
        for (SimMob m : mobs(InfernoNpc.JAD)) {
            if (m.index == splitIndex) {
                return m;
            }
        }
        return null;
    }

    /** Two Jads whose next attacks start on the same tick, or an empty list. */
    protected List<SimMob> syncedJads() {
        List<SimMob> jads = mobs(InfernoNpc.JAD);
        for (SimMob a : jads) {
            for (SimMob b : jads) {
                if (a.index < b.index && a.attackDelay > 0 && a.attackDelay == b.attackDelay) {
                    return List.of(a, b);
                }
            }
        }
        return List.of();
    }

    /** Picks which of two synced Jads to hold off and for how long: the first choice that can be walked from here. */
    private boolean startSplit() {
        if (s.tick() < splitRetryTick) {
            return false;
        }
        List<SimMob> pair = syncedJads();
        if (pair.isEmpty()) {
            return false;
        }
        for (boolean sturdy : new boolean[] {true, false}) {
            for (int ticks : SPLIT_TICKS) {
                for (SimMob jad : pair) {
                    int due = s.tick() + jad.attackDelay;
                    if (sharesTick(jad, due + ticks) || sturdy && sharesTick(jad, due + ticks - 1)) {
                        continue;
                    }
                    if (splitWalkable(jad, due, ticks)) {
                        splitIndex = jad.index;
                        splitDueTick = due;
                        splitTicks = ticks;
                        splitFrom = s.player();
                        return true;
                    }
                }
            }
        }
        splitRetryTick = s.tick() + pair.get(0).attackDelay + 1;
        return false;
    }

    /** Another Jad starts an attack on {@code tick}, going by its own rhythm. */
    private boolean sharesTick(SimMob jad, int tick) {
        for (SimMob other : mobs(InfernoNpc.JAD)) {
            if (other != jad && other.attackDelay > 0 && other.speed > 0
                    && Math.floorMod(tick - s.tick() - other.attackDelay, other.speed) == 0) {
                return true;
            }
        }
        return false;
    }

    /** Walks the split through with the Jad following: is there a tile for every tick of it? */
    private boolean splitWalkable(SimMob jad, int due, int ticks) {
        int savedDue = splitDueTick;
        int savedTicks = splitTicks;
        splitDueTick = due;
        splitTicks = ticks;
        Tile at = s.player();
        Tile jadAt = jad.at();
        boolean ok = due - 2 - s.tick() >= stepsToEdge(at, jadAt);
        for (int landing = s.tick() + 1; ok && landing <= due + ticks - 2; landing++) {
            Tile step = at;
            if (landing >= due - 1 || due - 1 - landing <= stepsToEdge(at, jadAt)) {
                step = splitStep(at, jad, jadAt, landing);
            }
            if (step == null) {
                ok = false;
                break;
            }
            jadAt = outOfReach(at, jad, jadAt) ? stepToward(jadAt, at) : jadAt;
            at = step;
        }
        splitDueTick = savedDue;
        splitTicks = savedTicks;
        return ok;
    }

    /**
     * Where to stand next tick: up to the edge of the Jad's reach before its attack is due, beyond it
     * (allowing for the step it takes after us) while it is held off. Null when no tile does it.
     */
    private Tile splitStep(Tile from, SimMob jad, Tile jadAt, int landing) {
        boolean holdOff = landing >= splitDueTick - 1;
        Tile jadNext = outOfReach(from, jad, jadAt) ? stepToward(jadAt, from) : jadAt;
        if (holdOff && outOfReach(from, jad, jadNext)) {
            return from;
        }
        Tile best = null;
        int bestSlack = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                Tile tile = from.plus(dx, dy);
                if ((dx == 0 && dy == 0) || !splitStandable(from, tile, jad)) {
                    continue;
                }
                if (dx != 0 && dy != 0 && (!los.isWalkable(from.plus(dx, 0)) || !los.isWalkable(from.plus(0, dy)))) {
                    continue;
                }
                int slack = reachSlack(tile, jad, jadNext);
                if (holdOff) {
                    // The nearest tile that is out of reach: room to step again is what runs out.
                    if (slack >= 1 && (best == null || slack < bestSlack)) {
                        best = tile;
                        bestSlack = slack;
                    }
                } else if (inReach(tile, jad, jadNext) && slack > reachSlack(from, jad, jadNext)
                        && (best == null || slack > bestSlack)) {
                    best = tile;
                    bestSlack = slack;
                }
            }
        }
        return best != null || holdOff ? best : from;
    }

    /** Walkable, not next to a Jad, and every other Jad that reaches us now still does. */
    private boolean splitStandable(Tile from, Tile tile, SimMob held) {
        if (!los.isWalkable(tile)) {
            return false;
        }
        for (SimMob j : mobs(InfernoNpc.JAD)) {
            if (gapFrom(tile, j) < 2) {
                return false;
            }
            if (j != held && inReach(from, j, j.at()) && !inReach(tile, j, j.at())) {
                return false;
            }
        }
        return true;
    }

    /** Tiles beyond the Jad's reach by both ways of measuring it; 0 or less is not safely out. */
    private static int reachSlack(Tile tile, SimMob jad, Tile jadAt) {
        return Math.min(tile.chebyshev(jadAt) - JAD_REACH, Los.gap(tile, jad.size, jadAt) - JAD_REACH_GAP);
    }

    private static boolean outOfReach(Tile tile, SimMob jad, Tile jadAt) {
        return reachSlack(tile, jad, jadAt) >= 1;
    }

    private static boolean inReach(Tile tile, SimMob jad, Tile jadAt) {
        return tile.chebyshev(jadAt) <= JAD_REACH && Los.gap(tile, jad.size, jadAt) <= JAD_REACH_GAP;
    }

    /** Steps still to walk before the next one leaves the Jad's reach. */
    private static int stepsToEdge(Tile tile, Tile jadAt) {
        return Math.max(0, JAD_REACH - tile.chebyshev(jadAt));
    }

    private static Tile stepToward(Tile from, Tile to) {
        return from.plus(Integer.signum(to.x() - from.x()), Integer.signum(to.y() - from.y()));
    }

    @Override
    protected int brewLimit(boolean inCombat) {
        if (canHeal() && (wave == Arena.WAVE_JAD || wave == Arena.WAVE_TRIPLE_JAD)) {
            return JAD_BREW_AT;
        }
        return super.brewLimit(inCombat);
    }

    protected boolean canShoot(SimMob mob) {
        int reach = mob == barrageTag ? SPELL_RANGE : s.gear().rangedReach();
        return hittable(mob) && los.playerSeesMob(s.player(), mob, mob.at(), reach);
    }

    /** A mob still in its spawn delay cannot be hit yet. */
    protected boolean hittable(SimMob mob) {
        return mob.age <= 0;
    }

    protected boolean canTagBySpell() {
        return s.gear().mage() && s.canFreeze();
    }

    /** Within spell distance but beyond the weapon. */
    protected boolean onlyBySpell(SimMob mob) {
        Tile here = s.player();
        return build.lowDps
                && canTagBySpell()
                && hittable(mob)
                && !los.playerSeesMob(here, mob, mob.at(), s.gear().rangedReach())
                && los.playerSeesMob(here, mob, mob.at(), SPELL_RANGE);
    }

    /** Jad checks first, everything else through the normal threat predictor. */
    protected void bossPrayer() {
        PrayerPlanner.Decision generic = prayers.decide(s);
        int actTick = s.tick() + 1;
        List<GameState.JadAttack> due = new ArrayList<>();
        GameState.JadAttack next = null;
        for (GameState.JadAttack p : s.jadAttacks()) {
            if (p.checkTick() == actTick) {
                due.add(p);
            } else if (p.checkTick() > actTick && (next == null || p.checkTick() < next.checkTick())) {
                next = p;
            }
        }
        if (!due.isEmpty()) {
            decision = jadCheck(generic, due);
        } else if (jadMeleeDue()) {
            // Its magic and ranged attacks are answered three ticks after they start; its melee hits at once.
            generic.overhead = Style.MELEE;
            generic.reason = "jad in melee range";
            decision = generic;
        } else {
            // Nothing else needs the overhead: already show the style of the Jad attack in the air.
            if (generic.overhead == null && next != null) {
                generic.overhead = next.style();
                generic.reason = "jad attack in the air";
            }
            decision = generic;
        }
        plan.overhead = decision.overhead;
        plan.prayerReason = decision.reason;
        plan.fallbackOverhead = fallbackOverhead();
    }

    /** A Jad next to us whose attack is due: it may melee. */
    private boolean jadMeleeDue() {
        Tile here = s.player();
        for (SimMob j : mobs(InfernoNpc.JAD)) {
            if (j.hp > 0 && j.attackDelay <= 1 && gapFrom(here, j) < 2) {
                return true;
            }
        }
        return false;
    }

    /**
     * Jad's healers walk to their Jad until they are hit. An attack click on one at the very edge of
     * the weapon's reach is answered by the client walking us after it, up to two tiles: next to a Jad
     * if one is that close.
     */
    private boolean clickCouldWalkIntoJad(SimMob target) {
        if (target.type != InfernoNpc.JAD_HEALER || target.onPlayer || target.frozen > 0) {
            return false;
        }
        Tile here = s.player();
        if (los.playerSeesMob(here, target, target.at(), s.gear().rangedReach() - 1)) {
            return false;
        }
        return mobs(InfernoNpc.JAD).stream().anyMatch(j -> gapFrom(here, j) <= 3);
    }

    /** One tile of slack for the blowpipe on a healer that is still walking to its Jad. */
    @Override
    protected boolean blowpipeReach(SimMob target, Tile at) {
        if (target.type == InfernoNpc.JAD_HEALER && !target.onPlayer && target.frozen <= 0) {
            return build.useBlowpipe && los.playerSeesMob(s.player(), target, at, BLOWPIPE_RANGE - 1);
        }
        return super.blowpipeReach(target, at);
    }

    /** The overhead for a tick Jad checks on. Several Jads with different styles: cover the majority. */
    private PrayerPlanner.Decision jadCheck(PrayerPlanner.Decision generic, List<GameState.JadAttack> due) {
        long magic = due.stream().filter(p -> p.style() == Style.MAGIC).count();
        Style overhead = magic >= due.size() - magic ? Style.MAGIC : Style.RANGE;
        PrayerPlanner.Decision d = new PrayerPlanner.Decision();
        d.overhead = overhead;
        d.reason = "jad check";
        d.threats = generic.threats;
        d.coinFlips = generic.coinFlips;
        for (GameState.JadAttack p : due) {
            if (p.style() == overhead) {
                continue;
            }
            for (SimMob m : s.mobs()) {
                if (m.index == p.jadIndex()) {
                    d.uncovered.add(m);
                }
            }
        }
        for (Threats.Threat t : generic.threats) {
            if (t.kind == Threats.Kind.ATTACK && !(t.styles.size() == 1 && t.styles.get(0) == overhead)) {
                d.uncovered.add(t.mob);
            }
        }
        return d;
    }

    /** A brew overheals: enough of a buffer on the Jad waves to survive one missed hit. */
    protected void overheal(int wave) {
        // With blood healing the damage here is healer chip, which the healers pay back.
        if (canHeal() || wave == Arena.WAVE_ZUK || !s.canDrink()) {
            return;
        }
        if (s.hp() <= s.maxHp() && doses(Potion.BREW) > 12) {
            drink(Potion.BREW);
        }
    }

    protected SimMob focus() {
        for (SimMob m : s.mobs()) {
            if (m.index == focusIndex && m.type == InfernoNpc.JAD && m.alive()) {
                return m;
            }
        }
        return null;
    }

    /** Untagged healers first (one hit stops them healing), then one Jad at a time. */
    protected SimMob jadWaveTarget() {
        SimMob healer = untaggedHealer();
        if (healer != null) {
            return healer;
        }
        List<SimMob> jads = mobs(InfernoNpc.JAD).stream().filter(j -> j.hp > 0 && canShoot(j)).collect(Collectors.toUnmodifiableList());
        SimMob focus = focus();
        // Two Jads on one tick: killing either of them ends it.
        List<SimMob> synced = syncedJads().stream().filter(jads::contains).collect(Collectors.toUnmodifiableList());
        if (!synced.isEmpty() && (focus == null || !synced.contains(focus))) {
            focus = null;
            jads = synced;
        }
        if (focus != null && jads.contains(focus)) {
            return focus;
        }
        focus = jads.stream().min(Comparator.comparingInt(j -> j.hp)).orElse(null);
        focusIndex = focus == null ? -1 : focus.index;
        return focus;
    }

    /** Healers still healing their Jad, in reach or not. */
    protected List<SimMob> healingHealers() {
        return mobs(InfernoNpc.JAD_HEALER).stream().filter(h -> h.age <= 0 && !h.onPlayer && !h.tagInFlight).collect(Collectors.toUnmodifiableList());
    }

    protected SimMob untaggedHealer() {
        Tile here = s.player();
        return healingHealers().stream()
                .filter(this::canShoot)
                .min(Comparator.comparingInt(m -> Math.max(Math.abs(m.x - here.x()), Math.abs(m.y - here.y()))))
                .orElse(null);
    }

    protected int gapFrom(Tile tile, SimMob mob) {
        return Los.gap(tile, mob);
    }

    private int nearCount(SimMob a, List<SimMob> group) {
        int n = 0;
        for (SimMob b : group) {
            if (Math.abs(a.x - b.x) <= 1 && Math.abs(a.y - b.y) <= 1) {
                n++;
            }
        }
        return n;
    }

    protected int pace(int minEnergy) {
        return s.running() && s.runEnergy() > minEnergy ? 2 : 1;
    }

    /**
     * A healer out of weapon reach is hit with a spell if within 10 tiles, else walked to; with nothing
     * left to tag, close in on the Jad being killed. Returns true when the tick was spent moving or casting.
     */
    protected boolean jadWaveReposition(SimMob target) {
        if (bloodHealers()) {
            return true;
        }
        if (!build.lowDps) {
            return false;
        }
        Tile here = s.player();
        List<SimMob> jads = mobs(InfernoNpc.JAD);
        List<SimMob> healing = healingHealers();
        // Stand at main-weapon reach: walking in to blowpipe distance costs the run energy Zuk needs.
        int reach = s.gear().rangedReach();

        if (!healing.isEmpty()) {
            if (target != null && target.type == InfernoNpc.JAD_HEALER) {
                return false; // one is in weapon reach: shoot it
            }
            List<SimMob> castable = healing.stream().filter(h -> los.playerSeesMob(here, h, h.at(), SPELL_RANGE)).collect(Collectors.toUnmodifiableList());
            if (!castable.isEmpty() && canTagBySpell() && s.attackDelay() <= 1) {
                SimMob pick = castable.get(0);
                for (SimMob b : castable) {
                    if (nearCount(b, healing) > nearCount(pick, healing)) {
                        pick = b;
                    }
                }
                plan.cast(TickPlan.Spell.FREEZE, pick);
                castThisTick = true;
                return true;
            }
            SimMob nearest = healing.stream().min(Comparator.comparingInt(h -> gapFrom(here, h))).orElseThrow();
            return stepIntoReach(nearest, s.gear().rangedReach(), jads);
        }

        SimMob jad = target != null && target.type == InfernoNpc.JAD ? target : null;
        if (jad != null && gapFrom(here, jad) > reach) {
            return stepIntoReach(jad, reach, jads);
        }
        if (jads.stream().anyMatch(j -> gapFrom(here, j) < 2)) {
            return stepIntoReach(jad != null ? jad : jads.get(0), reach, jads); // a Jad next to us melees: back off
        }
        if (target == null && !jads.isEmpty()) {
            SimMob weakest = jads.stream().min(Comparator.comparingInt(j -> j.hp)).orElseThrow();
            return stepIntoReach(weakest, reach, jads);
        }
        return false;
    }

    /** Jad waves: healers on us and bunched up are several heals per cast. */
    private boolean bloodHealers() {
        if (!canHeal() || s.tick() < bloodPausedUntil || s.attackDelay() > 1 || missingHp() < 12) {
            return false;
        }
        Tile here = s.player();
        List<SimMob> healers = mobs(InfernoNpc.JAD_HEALER).stream().filter(h -> h.age <= 0 && h.hp > 0).collect(Collectors.toUnmodifiableList());
        SimMob pick = null;
        int pickNear = 0;
        for (SimMob a : healers) {
            if (!los.playerSeesMob(here, a, a.at(), SPELL_RANGE)) {
                continue;
            }
            int near = 0;
            for (SimMob b : healers) {
                if (Math.abs(a.x - b.x) <= 1 && Math.abs(a.y - b.y) <= 1) {
                    near++;
                }
            }
            if (pick == null || near > pickNear) {
                pick = a;
                pickNear = near;
            }
        }
        if (pick == null || pickNear < 2) {
            return false;
        }
        if (!bloodIsHealing()) {
            return false;
        }
        plan.cast(TickPlan.Spell.BLOOD, pick);
        castThisTick = true;
        return true;
    }

    /**
     * Counts blood casts on the healers and what they gave back. Casts that keep splashing never end by
     * themselves (the healers' chip keeps hitpoints missing) and Jad is not being shot meanwhile, so
     * after a few casts without a net gain the weapon gets its turn back for a while.
     */
    private boolean bloodIsHealing() {
        boolean newCast = s.tick() - lastBloodTick > 1; // one cast is planned on up to three ticks running
        lastBloodTick = s.tick();
        if (!newCast) {
            return true;
        }
        if (bloodCasts == 0) {
            bloodHpBefore = s.hp();
        }
        if (bloodCasts < BLOOD_TRIES) {
            bloodCasts++;
            return true;
        }
        bloodCasts = 0;
        if (s.hp() - bloodHpBefore >= BLOOD_MIN_GAIN) {
            return true;
        }
        bloodPausedUntil = s.tick() + BLOOD_PAUSE_TICKS;
        return false;
    }

    /** One step along the shortest path to a tile within {@code reach} of {@code mob} that is not next to a Jad. */
    protected boolean stepIntoReach(SimMob mob, int reach, List<SimMob> jads) {
        Tile here = s.player();
        Predicate<Tile> clear = tile -> jads.stream().noneMatch(j -> gapFrom(tile, j) < 2);
        Predicate<Tile> reaches = tile -> los.playerSeesMob(tile, mob, mob.at(), reach);
        Predicate<Tile> standable = tile -> los.isWalkable(tile) && clear.test(tile);
        if (clear.test(here) && reaches.test(here)) {
            return false;
        }
        Tile step = firstStepTo(here, standable, reaches);
        if (step != null) {
            // At a walk: the energy is for Zuk's shield.
            plan.run = Boolean.FALSE;
            plan.move(step);
            return true;
        }
        // No Jad-clear route: the nearest tile that reaches, by straight distance.
        Tile best = null;
        int bestDist = Integer.MAX_VALUE;
        for (int x = here.x() - 14; x <= here.x() + 14; x++) {
            for (int y = here.y() - 14; y <= here.y() + 14; y++) {
                Tile tile = new Tile(x, y);
                int d = tile.chebyshev(here);
                if (d > 0 && d < bestDist && standable.test(tile) && reaches.test(tile)) {
                    bestDist = d;
                    best = tile;
                }
            }
        }
        if (best == null) {
            return false;
        }
        plan.move(best);
        return true;
    }

    /** Breadth-first over {@code standable} tiles: the first step of the shortest path to a tile where {@code goal} holds, or null. */
    private Tile firstStepTo(Tile from, Predicate<Tile> standable, Predicate<Tile> goal) {
        Map<Integer, Tile> parent = new HashMap<>();
        parent.put(from.key(), null);
        List<Tile> queue = new ArrayList<>();
        queue.add(from);
        for (int head = 0; head < queue.size() && head < 1500; head++) {
            Tile node = queue.get(head);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    Tile tile = node.plus(dx, dy);
                    if ((dx == 0 && dy == 0) || parent.containsKey(tile.key()) || !standable.test(tile)) {
                        continue;
                    }
                    // No cutting corners past something solid.
                    if (dx != 0 && dy != 0 && (!los.isWalkable(node.plus(dx, 0)) || !los.isWalkable(node.plus(0, dy)))) {
                        continue;
                    }
                    parent.put(tile.key(), node);
                    if (goal.test(tile)) {
                        Tile step = tile;
                        while (!from.equals(parent.get(step.key()))) {
                            step = parent.get(step.key());
                        }
                        return step;
                    }
                    queue.add(tile);
                }
            }
        }
        return null;
    }

    protected void shoot(SimMob target) {
        if (target != null && target == barrageTag && canShoot(target)) {
            if (s.attackDelay() <= 1) {
                plan.cast(TickPlan.Spell.FREEZE, target);
                castThisTick = true;
            } else {
                plan.clearTarget();
            }
            return;
        }
        if (target != null && canShoot(target) && clickCouldWalkIntoJad(target)) {
            if (canTagBySpell() && s.attackDelay() <= 1 && los.playerSeesMob(s.player(), target, target.at(), SPELL_RANGE)) {
                plan.cast(TickPlan.Spell.FREEZE, target);
                castThisTick = true;
            } else {
                plan.clearTarget();
            }
            return;
        }
        if (target != null && canShoot(target)) {
            prepareShot(target);
            plan.attack(target);
        } else {
            plan.clearTarget(); // never keep a target we cannot see: the client would walk us toward it
        }
    }
}
