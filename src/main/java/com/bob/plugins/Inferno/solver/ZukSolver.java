package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.Arena;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.state.GameState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * Wave 69: TzKal-Zuk. The player keeps inside the span the shield will cover whenever Zuk fires; slow
 * builds leave it in between to pull and kill sets, kill Zuk's healers and pace Zuk's thresholds
 * against the set timer.
 */
public class ZukSolver extends JadSolver {

    private static final int LANE_Y = Arena.LANE_Y;
    private static final int SHIELD_MAX_Y = Arena.SHIELD_MAX_Y;
    private static final int LANE_MIN_X = 11;
    private static final int LANE_MAX_X = 39;
    private static final int SHIELD_WIDTH = Arena.SHIELD_WIDTH;
    /** Where the mager and ranger of a set appear (south-west tiles; 4x4 and 3x3). */
    private static final Tile SET_MAGER = new Tile(20, 21);
    private static final Tile SET_RANGER = new Tile(29, 21);
    /** Something worth doing on the Zuk wave. A null {@code mob} means: just be where {@code sees} holds. */
    private static final class ZukJob {
        private final SimMob mob;
        private final int[] reaches;
        private final BiPredicate<Tile, Integer> sees;

        ZukJob(SimMob mob, int[] reaches, BiPredicate<Tile, Integer> sees) {
            this.mob = mob;
            this.reaches = reaches;
            this.sees = sees;
        }

        public SimMob mob() {
            return mob;
        }

        public int[] reaches() {
            return reaches;
        }

        public BiPredicate<Tile, Integer> sees() {
            return sees;
        }
    }
    /** The shield as the lane maths steps it forward. */
    private static final class Track {
        private final int x;
        private final boolean east;
        private final int frozen;

        Track(int x, boolean east, int frozen) {
            this.x = x;
            this.east = east;
            this.frozen = frozen;
        }

        public int x() {
            return x;
        }

        public boolean east() {
            return east;
        }

        public int frozen() {
            return frozen;
        }
    }

    /** Slow builds dodge sparks tile by tile. Off = weave under the shield. */
    public boolean sparkEvasion = true;
    /** Slow builds leave the shield between Zuk's attacks. Off = stay behind it at all times. */
    public boolean leaveShield = true;
    /** Keep a set mager that is on us alive under Protect from Magic instead of killing it. */
    public boolean leaveMager = false;
    /** Hold a set mob's tagging shot for the tick that keeps it off the other set mob's and Jad's tick. */
    public boolean tagTiming = true;
    /**
     * A pull that would put both set mobs on one tick may wait for a tick that does not, even when the
     * wait lets the mob hit the shield once more. Off = the pull only ever waits when that is free.
     */
    public boolean tagMayCostShieldHit = true;
    /**
     * The shot that takes Zuk below 240 waits for the shield to be where all four healers can be tagged
     * from behind it within a few ticks. Off = push as soon as the hold at 240 ends.
     */
    public boolean healerTiming = true;
    /** Why this tick's Zuk plan differs from the plain one; shown as the task. */
    private String zukNote;
    /** For the overlay: where the shield's west tile will be when this tick's plan takes effect. */
    public int shieldWestNextTick = -1;

    protected boolean zukSeen;
    /** Zuk thresholds already waited at (see holdZuk). */
    protected final Set<Integer> waitedFor = new HashSet<>();
    protected Integer holdingAt;
    protected boolean zukHeld;
    protected int lastSetTimer;
    /** Our tiles at the end of the last three ticks, oldest first. */
    protected final List<Tile> trail = new ArrayList<>();
    protected Integer lastShieldX;

    @Override
    public TickPlan act(GameState state) {
        if (state.wave() != Arena.WAVE_ZUK) {
            return super.act(state);
        }
        if (zukIsDead(state)) {
            TickPlan leftovers = clearLeftovers(state);
            return leftovers != null ? leftovers : super.act(state);
        }
        beginBossTick(state);
        zukNote = null;
        markPendingTags();
        followShield(zukTarget());
        plan.task = zukNote != null ? zukNote : "Zuk";
        shieldGuard();
        rememberAttack();
        return finishBossTick();
    }

    @Override
    protected void startWave(int newWave) {
        super.startWave(newWave);
        if (newWave != Arena.WAVE_ZUK) {
            zukSeen = false;
            waitedFor.clear();
            setsWaited.clear();
            paidWaits.clear();
            paidWaitTick.clear();
            healerWaitTicks = 0;
            healerWaitTick = -1;
            healerSitOut = false;
            healerSitOutSpawn = -1;
            healerSetsSatOut = 0;
            pendingTag.clear();
            holdingAt = null;
            lastShieldX = null;
            trail.clear();
        }
    }

    @Override
    protected boolean canShoot(SimMob mob) {
        if (mob.type == InfernoNpc.ZUK && !zukShootableFrom(s.player(), mob)) {
            return false;
        }
        return super.canShoot(mob);
    }

    /** A hit during a set mob's spawn delay already switches its target; slow builds use that to pull it off the shield. */
    @Override
    protected boolean hittable(SimMob mob) {
        return super.hittable(mob) || (build.lowDps && wave == Arena.WAVE_ZUK);
    }

    @Override
    protected void shoot(SimMob target) {
        if (wave == Arena.WAVE_ZUK && tagTiming && target != null && untaggedSetMob(target) && canShoot(target) && tagShouldWait(target)) {
            if (s.attackDelay() > 1) {
                plan.clearTarget(); // nothing can fire this tick anyway: do not queue the tag for a bad tick
                return;
            }
            SimMob meanwhile = shotWhileTagWaits(target);
            // shotWhileTagWaits asked about the other mob too: ask again for this one.
            boolean waits = tagShouldWait(target);
            boolean free = waitIsFree;
            if (meanwhile != null) {
                waitedFor(target, waits && !free);
                super.shoot(meanwhile);
                return;
            }
            if (tagLandsOnTakenTick(target) || (waits && free)) {
                waitedFor(target, waits && !free);
                plan.clearTarget(); // an idle tick, or a whole set with two attackers on one tick
                zukNote = "Zuk: timing the pull";
                return;
            }
            // Every wait is either free or the way out of a clash, so this is not reached; if it ever is, the tag goes now.
        }
        super.shoot(target);
    }

    /** This tick the pull of {@code mob} waits. Waits at the shield's expense are counted, one per run of ticks. */
    private void waitedFor(SimMob mob, boolean atShieldsExpense) {
        if (!atShieldsExpense) {
            return;
        }
        Integer last = paidWaitTick.put(mob.index, s.tick());
        if (last == null || s.tick() - last >= SET_MOB_SPEED) {
            paidWaits.merge(mob.index, 1, Integer::sum);
        }
    }

    private static boolean untaggedSetMob(SimMob mob) {
        return (mob.type == InfernoNpc.MAGER || mob.type == InfernoNpc.RANGER) && !mob.onPlayer && !mob.tagInFlight;
    }

    /**
     * A set mob that switches to us attacks no sooner than two ticks after the switch. Left alone the
     * ranger attacks two ticks after the mager; a tag that lands on its attack tick pushes it back by
     * two, onto the mager's tick, for the rest of its life (one overhead then covers only one of them),
     * and a tag that lands the tick before pushes it back by one. The same goes for the mager, and for
     * either of them against Jad's check tick.
     *
     * So the tagging shot may wait for a tick that leaves the mob clear of the other set mob and of Jad.
     * The shield has one pool of hitpoints for the whole fight, and every attack a set mob makes before
     * it is tagged comes out of it, so a wait is normally only taken when the later shot lets the mob
     * hit the shield no more often than a shot sent now. The one exception is a shot that would land the
     * mob exactly on a taken tick (see {@link #mayCostShieldHits}). Nothing waits once the shield is low.
     */
    private boolean tagShouldWait(SimMob mob) {
        return tagWait(mob) > 0;
    }

    /** Ticks the tag should wait for (1 to 3, the shortest wait that leaves the mob on a better tick), or 0. */
    private int tagWait(SimMob mob) {
        waitIsFree = false;
        int next = nextAttackIn(mob);
        if (next < 0 || shieldHp() < SHIELD_CLASH_FLOOR) {
            return 0;
        }
        List<Integer> taken = takenTicks(mob);
        if (taken.isEmpty()) {
            return 0;
        }
        int lands = hitLandsIn(mob);
        int now = tagQuality(next, lands, taken);
        if (now > 0 && shieldHp() < SHIELD_FLOOR) {
            return 0;
        }
        int unavoidable = shieldHitsUntil(next, lands);
        for (int wait = 1; wait < SET_MOB_SPEED; wait++) {
            int extra = shieldHitsUntil(next, lands + wait) - unavoidable;
            if (extra > 0 && !mayCostShieldHits(mob, extra, now == 0)) {
                break; // every later tick costs at least as much
            }
            if (tagQuality(next, lands + wait, taken) > now) {
                waitIsFree = extra == 0;
                return wait;
            }
        }
        return 0;
    }

    /** Set by {@link #tagShouldWait}: the wait it found costs the shield nothing, so it is worth an idle tick. */
    private boolean waitIsFree;

    /**
     * Attacks the mob makes on the shield if the tag lands in {@code lands} ticks. An attack due on the
     * landing tick itself is not made: the mob flinches, and the turn puts the attack off by two ticks
     * and sends it at us.
     */
    private static int shieldHitsUntil(int next, int lands) {
        return lands <= next ? 0 : 1 + (lands - next - 1) / SET_MOB_SPEED;
    }

    /**
     * A wait that lets the mob hit the shield once more than tagging now would: only to get out of an
     * outright clash, only while the shield is above the floor, and at most twice per set mob (a pull
     * can be called off by the shield guard after its wait has started). A set with two attackers on one
     * tick costs well over a hundred hitpoints; a shield hit is 18 to 36 of the shield's 600.
     * Off = a wait never costs the shield anything.
     */
    private boolean mayCostShieldHits(SimMob mob, int extra, boolean clash) {
        if (!clash || !tagMayCostShieldHit || extra > 1 || shieldHp() < SHIELD_FLOOR) {
            return false;
        }
        // A wait that is already running may go on; a new one needs one of the two left.
        Integer last = paidWaitTick.get(mob.index);
        boolean running = last != null && s.tick() - last < SET_MOB_SPEED;
        return running || paidWaits.getOrDefault(mob.index, 0) < MAX_PAID_WAITS;
    }

    private static final int MAX_PAID_WAITS = 2;
    /** Set mob index to the waits at the shield's expense its pull has had, and the last tick of the latest one. */
    private final Map<Integer, Integer> paidWaits = new HashMap<>();
    private final Map<Integer, Integer> paidWaitTick = new HashMap<>();

    /** The ticks (modulo the set mobs' speed) the other set mob attacks on and Jad checks on. */
    private List<Integer> takenTicks(SimMob mob) {
        List<Integer> taken = new ArrayList<>();
        for (SimMob other : concat(mobs(InfernoNpc.MAGER), mobs(InfernoNpc.RANGER))) {
            if (other != mob && other.hp > 0 && nextAttackIn(other) >= 0) {
                taken.add(Math.floorMod(nextAttackIn(other), SET_MOB_SPEED));
            }
        }
        for (SimMob jad : mobs(InfernoNpc.JAD)) {
            if (jad.hp > 0 && jadCheckPhase(jad) >= 0) {
                taken.add(jadCheckPhase(jad));
            }
        }
        return taken;
    }

    /** A tag fired now would put the mob exactly on a taken tick. */
    private boolean tagLandsOnTakenTick(SimMob mob) {
        int next = nextAttackIn(mob);
        return next >= 0 && tagQuality(next, hitLandsIn(mob), takenTicks(mob)) == 0;
    }

    /** Below this the shield cannot afford a hit spent on a margin: only an outright clash is still waited out. */
    private static final int SHIELD_FLOOR = 250;
    /** Below this nothing waits: tags go out at once. */
    private static final int SHIELD_CLASH_FLOOR = 100;

    private int shieldHp() {
        return mobs(InfernoNpc.SHIELD).stream().mapToInt(m -> m.hp).max().orElse(InfernoNpc.SHIELD.maxHp);
    }

    /**
     * Something to shoot on a tick the tag is waiting: the other set mob, else Zuk. Only if the tag, sent
     * when the weapon is back, is still one the wait would accept.
     */
    private SimMob shotWhileTagWaits(SimMob waiting) {
        for (SimMob other : concat(mobs(InfernoNpc.MAGER), mobs(InfernoNpc.RANGER))) {
            boolean ready = other != waiting && other.hp > 0 && canShoot(other) && (!untaggedSetMob(other) || !tagShouldWait(other));
            if (ready && tagKeepsAfter(waiting, weaponSpeedOn(other))) {
                return other;
            }
        }
        GameState.Zuk z = s.zuk();
        SimMob zuk = z == null ? null : z.zuk();
        if (zuk != null && zuk.alive() && canShoot(zuk) && !holdZuk(z) && tagKeepsAfter(waiting, weaponSpeedOn(zuk))) {
            return zuk;
        }
        return null;
    }

    /**
     * The tag sent {@code delay} ticks from now, when the weapon is back, is as good as waiting: it
     * leaves the mob on a better tick than a tag sent now, and it lets the mob hit the shield no more
     * often than the wait itself would. A shot that only brings the tag back to an equally good tick is
     * not worth it: the idle tick the wait is asking for would do better.
     */
    private boolean tagKeepsAfter(SimMob waiting, int delay) {
        int wait = tagWait(waiting);
        if (wait <= 0) {
            return false;
        }
        int next = nextAttackIn(waiting);
        int lands = hitLandsIn(waiting);
        List<Integer> taken = takenTicks(waiting);
        return tagQuality(next, lands + delay, taken) > tagQuality(next, lands, taken)
                && shieldHitsUntil(next, lands + delay) <= shieldHitsUntil(next, lands + wait);
    }

    private int weaponSpeedOn(SimMob mob) {
        return s.gear().blowpipe() && blowpipeReach(mob) ? BLOWPIPE_SPEED : s.gear().weaponSpeed();
    }

    private static final int BLOWPIPE_SPEED = 2;

    /** Ticks until the mob's next attack if nothing changes; -1 when its rhythm is not known. */
    private static int nextAttackIn(SimMob mob) {
        if (mob.age > 0) {
            return mob.age - 1;
        }
        return mob.attackDelay > 0 ? mob.attackDelay : -1;
    }

    /** Ticks from now until a shot ordered this tick lands on the mob. */
    private int hitLandsIn(SimMob mob) {
        return Math.max(0, s.attackDelay() - 1) + tagFlight(mob);
    }

    /** Ticks from the shot being fired to the mob turning. */
    private int tagFlight(SimMob mob) {
        if (mob == barrageTag) {
            return spellLandsIn(gapFrom(s.player(), mob));
        }
        if (s.gear().blowpipe() && blowpipeReach(mob)) {
            return DART_LANDS_IN;
        }
        return DART_LANDS_IN + (3 + gapFrom(s.player(), mob)) / 6;
    }

    /** Measured from the click to the tick the mob turns: blowpipe 3, crossbow at 6-7 tiles 4. */
    private static final int DART_LANDS_IN = 3;

    /** A spell is slow over the lane: 6 ticks from the click at 8-10 tiles (2 was measured up close). */
    private static int spellLandsIn(int gap) {
        return gap <= 3 ? 2 : 3 + (1 + gap) / 3;
    }

    /** 2 = clear of every taken tick even if the hit lands a tick early or late, 1 = clear if it lands as predicted, 0 = not clear. */
    private static int tagQuality(int next, int lands, List<Integer> taken) {
        if (taken.contains(phaseAfterTag(next, lands))) {
            return 0;
        }
        return taken.contains(phaseAfterTag(next, lands - 1)) || taken.contains(phaseAfterTag(next, lands + 1)) ? 1 : 2;
    }

    /** When the mob attacks (ticks from now, modulo its speed) once a hit landing in {@code lands} ticks has turned it. */
    private static int phaseAfterTag(int next, int lands) {
        int attack = next;
        while (attack < lands) {
            attack += SET_MOB_SPEED;
        }
        return Math.floorMod(Math.max(attack, lands + SWITCH_DELAY), SET_MOB_SPEED);
    }

    /** A mob that switches target attacks no sooner than this many ticks later. */
    private static final int SWITCH_DELAY = 2;

    /** Something outlived Zuk (a set that was still spawning): the ordinary wave solver handles it. */
    protected boolean zukIsDead(GameState state) {
        if (state.wave() != Arena.WAVE_ZUK) {
            return false;
        }
        boolean survivors = false;
        for (SimMob m : state.mobs()) {
            if (m.type == InfernoNpc.ZUK && m.alive()) {
                zukSeen = true;
                return false;
            }
            if (m.alive() && (m.type == InfernoNpc.MAGER || m.type == InfernoNpc.RANGER || m.type == InfernoNpc.JAD)) {
                survivors = true;
            }
        }
        return zukSeen && survivors;
    }

    /**
     * After Zuk: a set that was still spawning never attacks and never turns to us, so the wave solver
     * does not see it. Shoot it; once hit it is an ordinary mob. Null when there is already something to fight.
     */
    private TickPlan clearLeftovers(GameState state) {
        List<SimMob> left = new ArrayList<>();
        for (SimMob m : state.mobs()) {
            if (m.alive() && m.type.handled() || m.alive() && m.type == InfernoNpc.JAD) {
                left.add(m);
            }
        }
        if (left.isEmpty() || !Threats.hostileMobs(state).isEmpty()) {
            return null;
        }
        begin(state);
        Tile here = s.player();
        SimMob target = left.get(0);
        for (SimMob m : left) {
            if (gapFrom(here, m) < gapFrom(here, target)) {
                target = m;
            }
        }
        drinkPotions(false);
        castThisTick = false;
        plan.gear = TickPlan.Gear.RANGED;
        goal = null;
        prepareShot(target);
        plan.attack(target); // out of reach: the client walks us in
        plan.task = "Clearing leftovers";
        finish();
        return plan;
    }

    protected static final int ZUK_SHOT_HALF_WIDTH = 5;

    /** Zuk can only be shot from within 5 columns of its middle; from further out the click walks us toward it. */
    protected boolean zukShootableFrom(Tile tile, SimMob zuk) {
        int middle = zuk.x + (Math.max(1, zuk.size) - 1) / 2;
        return Math.abs(tile.x() - middle) <= ZUK_SHOT_HALF_WIDTH;
    }

    /** The shield's west tile {@code ticks} ticks from now. */
    protected int shieldX(Track shield, int ticks) {
        return shieldAfter(shield, ticks).x();
    }

    /** The shield {@code ticks} from now: where it is, which way it is heading and how long it still pauses. */
    protected Track shieldAfter(Track shield, int ticks) {
        GameState.Zuk z = s.zuk();
        int westEnd = z == null ? 10 : z.westEnd();
        int eastEnd = z == null ? 36 : z.eastEnd();
        int x = shield.x();
        boolean east = shield.east();
        int frozen = shield.frozen();
        for (int i = 0; i < ticks; i++) {
            if (frozen <= 0) {
                x += east ? 1 : -1;
                if (x <= westEnd) {
                    frozen = 5;
                    east = !east;
                }
                if (x >= eastEnd) {
                    frozen = 5;
                    east = !east;
                }
            }
            frozen--;
        }
        return new Track(x, east, Math.max(0, frozen));
    }

    protected boolean shieldAlive() {
        GameState.Zuk z = s.zuk();
        return z != null && z.shieldAlive();
    }

    /** What to shoot from where we stand, most urgent first. */
    protected SimMob zukTarget() {
        barrageTag = null;
        GameState.Zuk z = s.zuk();
        boolean shieldUp = shieldAlive();
        Predicate<SimMob> visible = m -> m.hp > 0 && canShoot(m) && (shieldUp || !build.lowDps || m.onPlayer);
        // With the shield gone, a set mob that never switched to us attacks nothing: slow builds leave it asleep.
        Predicate<SimMob> untagged = m -> !m.onPlayer && !m.tagInFlight && (shieldUp || !build.lowDps);
        Predicate<SimMob> onShield = m -> untagged.test(m) && canShoot(m);
        List<SimMob> rangers = mobs(InfernoNpc.RANGER);
        List<SimMob> magers = mobs(InfernoNpc.MAGER);
        List<SimMob> jads = mobs(InfernoNpc.JAD);
        List<SimMob> zukHealers = mobs(InfernoNpc.ZUK_HEALER);

        if (build.lowDps) {
            // Untagged healers out-heal a slow weapon several times over.
            for (SimMob h : zukHealers) {
                if (onShield.test(h)) {
                    return h;
                }
            }
        }
        for (SimMob m : concat(rangers, magers, jads)) {
            if (onShield.test(m)) {
                return m;
            }
        }
        // Short weapon: whatever still hits the shield is pulled with a spell, hardest hitter first.
        for (SimMob m : concat(jads, magers, rangers)) {
            if (untagged.test(m) && onlyBySpell(m)) {
                barrageTag = m;
                return m;
            }
        }

        // Healers that are on us die before the sets, Jad and Zuk.
        SimMob sparking = null;
        for (SimMob h : zukHealers) {
            if ((h.onPlayer || h.tagInFlight) && visible.test(h) && (sparking == null || healerRank(h) < healerRank(sparking))) {
                sparking = h;
            }
        }
        if (sparking != null) {
            return sparking;
        }

        if (build.lowDps) {
            // Jad's healers first, then whatever dies soonest (Jad counts double: its healers go with it).
            SimMob healerFirst = untaggedHealer();
            if (healerFirst != null) {
                return healerFirst;
            }
            SimMob soonest = null;
            for (SimMob m : concat(rangers, magers, jads)) {
                if (visible.test(m) && !zukSkips(m) && (soonest == null || killRank(m, jads) < killRank(soonest, jads))) {
                    soonest = m;
                }
            }
            if (soonest != null) {
                return soonest;
            }
        }
        for (SimMob m : concat(rangers, magers)) {
            if (visible.test(m)) {
                return m;
            }
        }
        SimMob healer = untaggedHealer();
        if (healer != null) {
            return healer;
        }
        for (SimMob m : jads) {
            if (visible.test(m)) {
                return m;
            }
        }
        for (SimMob h : zukHealers) {
            if (!h.onPlayer && !h.tagInFlight && canShoot(h)) {
                return h;
            }
        }

        SimMob zuk = z == null ? null : z.zuk();
        if (zuk == null || !zuk.alive() || !canShoot(zuk)) {
            return null;
        }
        return holdZuk(z) ? null : zuk;
    }

    private int healerRank(SimMob h) {
        return (blowpipeReach(h) ? 0 : 5000) + healerOrder(h);
    }

    /** Most damaged first; at equal hitpoints the pair nearest the middle of the lane. */
    private static int healerOrder(SimMob h) {
        return h.hp * 20 + Math.abs(h.x - ZUK_LANE_MIDDLE);
    }

    private static final int ZUK_LANE_MIDDLE = 25;

    /** A Jad this close to dying is finished before anything else is started. */
    private static final int JAD_FINISH_HP = 40;

    /**
     * Kill order among the set and Jad, lowest first: a nearly dead Jad, then a set mob that attacks on
     * Jad's check tick (one overhead cannot cover both, so it gets a free hit on every Jad attack of the
     * other style), then whatever dies soonest.
     */
    private double killRank(SimMob m, List<SimMob> jads) {
        if (m.type == InfernoNpc.JAD && m.hp <= JAD_FINISH_HP) {
            return -20_000 + m.hp;
        }
        if (m.onPlayer && sharesJadCheckTick(m, jads)) {
            return -10_000 + m.hp;
        }
        // Killing either of the two ends the clash: Jad goes first when it is the one with less left.
        if (m.type == InfernoNpc.JAD && concat(mobs(InfernoNpc.MAGER), mobs(InfernoNpc.RANGER)).stream()
                .anyMatch(o -> o.hp > 0 && o.onPlayer && sharesJadCheckTick(o, jads))) {
            return -10_000 + m.hp;
        }
        return ttk(m);
    }

    /** The set mager and ranger attack every 4 ticks, Jad every 8: once on Jad's check tick, always on it. */
    private boolean sharesJadCheckTick(SimMob m, List<SimMob> jads) {
        if ((m.type != InfernoNpc.MAGER && m.type != InfernoNpc.RANGER) || m.attackDelay <= 0) {
            return false;
        }
        int phase = Math.floorMod(m.attackDelay, SET_MOB_SPEED);
        return jads.stream().anyMatch(j -> j.hp > 0 && jadCheckPhase(j) == phase);
    }

    /** Jad's check tick, as ticks from now modulo the set mobs' attack speed; -1 while Jad's rhythm is not known. */
    private static int jadCheckPhase(SimMob jad) {
        return jad.attackDelay <= 0 ? -1 : Math.floorMod(jad.attackDelay + JAD_PRAYER_DELAY, SET_MOB_SPEED);
    }

    private static final int SET_MOB_SPEED = 4;
    /** Jad reads the overhead this many ticks after its attack animation starts. */
    private static final int JAD_PRAYER_DELAY = 3;

    private static double ttk(SimMob m) {
        return m.hp * (m.type == InfernoNpc.JAD ? 0.5 : 1);
    }

    @SafeVarargs
    private static List<SimMob> concat(List<SimMob>... lists) {
        List<SimMob> out = new ArrayList<>();
        for (List<SimMob> l : lists) {
            out.addAll(l);
        }
        return out;
    }

    /**
     * Zuk is left alone just above 600 and 240 while a set is due, so the set does not arrive in the
     * middle of Jad or the healers.
     */
    protected boolean holdZuk(GameState.Zuk z) {
        zukHeld = holdZukNow(z);
        if (!zukHeld && waitForHealerWindow(z)) {
            zukHeld = true;
            zukNote = healerSitOut ? "Zuk: sitting the set out before the healers" : "Zuk: waiting for the shield before the healers";
        }
        return zukHeld;
    }

    /** All four healers tagged within this many ticks of spawning, or the push waits for a better shield position. */
    private static final int HEALER_TAG_BUDGET = 11;
    /** A slower weapon set gets the best its own shots can do from any shield position, plus this. */
    private static final int HEALER_TAG_SLACK = 1;
    /** Ticks the push may wait for the shield while the set timer stands still; with it running, the timer ends the wait. */
    private static final int HEALER_WINDOW_MAX_WAIT = 150;
    /** With less than this left on the set timer Zuk is not pushed below 240: the set is sat out first. */
    private static final int HEALER_WINDOW_MIN_SET_TIMER = 60;
    /** Sets sat out for want of a window. After that the push goes the moment it may, so the fight cannot stall. */
    private static final int HEALER_WINDOW_MAX_SETS = 2;
    /**
     * Below this the shield is low (one badly pulled set took 204 off it in a logged run, an ordinary
     * one takes 50 to 75): a set sat out is a set it has to survive, so it sits out one at most.
     */
    private static final int HEALER_LOW_SHIELD = 200;
    private static final int HEALER_WINDOW_MAX_SETS_LOW_SHIELD = 1;
    private static final int SPELL_SPEED = 5;

    private int healerWaitTicks;
    private int healerWaitTick = -1;
    /** This tick's hold is a set being sat out, not a wait for the shield. */
    private boolean healerSitOut;
    /** The tick the set being sat out spawns on; -1 = none. */
    private int healerSitOutSpawn = -1;
    private int healerSetsSatOut;

    /**
     * The healers spawn the tick Zuk drops below 240, always on the same four tiles, and each one heals
     * Zuk every third tick until it is hit. While Zuk's enraged timer is still unknown we cannot leave the
     * shield, so how fast they can be tagged depends on where the shield is and which way it is going
     * when they appear: with the shield heading away from two of them, those stay out of reach for up
     * to 20 ticks and Zuk heals several hundred hitpoints.
     *
     * So inside the band where one shot can cross 240, a shot at Zuk is only sent when the shield,
     * on the tick that shot lands, lets all four be tagged from behind it within the budget.
     *
     * A wait that runs into the next set does not end in a push: the set is sat out and the wait starts
     * again once it is dead, for {@link #HEALER_WINDOW_MAX_SETS} sets at most (one with a low shield).
     */
    private boolean waitForHealerWindow(GameState.Zuk z) {
        if (!healerTiming || z.enraged() || !z.shieldKnown() || !z.shieldAlive() || !canTagBySpell()) {
            return false;
        }
        int hp = z.hp();
        if (hp < Arena.ZUK_HEALER_HP || hp > Arena.ZUK_HEALER_HP + MAX_HIT) {
            return false;
        }
        SimMob zuk = z.zuk();
        if (!mobs(InfernoNpc.ZUK_HEALER).isEmpty() || zuk == null) {
            return false;
        }
        healerSitOut = false;
        if (healerSitOutSpawn >= 0 && s.tick() >= healerSitOutSpawn) {
            // The set that was sat out has come and gone: a fresh wait for the shield.
            healerSitOutSpawn = -1;
            healerSetsSatOut++;
            healerWaitTicks = 0;
        }
        if (healerSetsSatOut >= (shieldHp() < HEALER_LOW_SHIELD ? HEALER_WINDOW_MAX_SETS_LOW_SHIELD : HEALER_WINDOW_MAX_SETS)) {
            return false; // sets this slow leave no window: push with all of the timer that is left
        }
        // Healers that come out just before a set are tagged while the set hits the shield, and a set
        // pulled late puts both of its mobs on one tick.
        if (!z.timerPaused() && z.setTimer() < HEALER_WINDOW_MIN_SET_TIMER) {
            healerSitOut = true;
            healerSitOutSpawn = s.tick() + z.setTimer();
            return true;
        }
        Track track = new Track(z.shieldX(), z.shieldEast(), z.shieldFrozen());
        int lead = Math.max(0, s.attackDelay() - 1) + DART_LANDS_IN + (3 + gapFrom(s.player(), zuk)) / 6;
        // The landing tick is an estimate: the tick before and after have to be good too.
        List<Integer> spawns = new ArrayList<>();
        for (int x : Arena.ZUK_HEALER_X) {
            spawns.add(x);
        }
        int budget = healerTagBudget(track, spawns);
        boolean good = true;
        for (int d = lead - 1; d <= lead + 1 && good; d++) {
            int at = Math.max(1, d);
            good = healerPlan(track, at, shieldAfter(track, at).x() + SHIELD_WIDTH / 2, spawns, 1).last <= budget;
        }
        if (good) {
            return false;
        }
        if (healerWaitTicks >= HEALER_WINDOW_MAX_WAIT && z.timerPaused()) {
            return false; // no set to sit out and no window in two passes of the shield
        }
        if (healerWaitTick != s.tick()) {
            healerWaitTick = s.tick();
            healerWaitTicks++;
        }
        return true;
    }

    /** One pass of the shield up and down its track, pauses at both ends included. */
    private static final int SHIELD_CYCLE = 62;

    /**
     * The tick the last healer has to be tagged by for a shield position to count as good. Two-tick darts
     * make 11; without a blowpipe four shots five ticks apart cannot get there from anywhere, so the
     * mark is the best these weapons manage over one pass of the shield.
     */
    private int healerTagBudget(Track track, List<Integer> spawns) {
        int best = 99;
        for (int d = 1; d <= SHIELD_CYCLE && best > HEALER_TAG_BUDGET - HEALER_TAG_SLACK; d++) {
            best = Math.min(best, healerPlan(track, d, shieldAfter(track, d).x() + SHIELD_WIDTH / 2, spawns, 1).last);
        }
        return Math.max(HEALER_TAG_BUDGET, best + HEALER_TAG_SLACK);
    }

    /** A tagging order for untagged healers and when each shot goes out, counted from the start of the plan. */
    static final class HealerPlan {
        int[] order = new int[0];
        boolean[] blowpipe = new boolean[0];
        /** Tick of the last tag; 99 = one of them cannot be reached from behind the shield in time. */
        int last = 99;
        /** Sum of the tag ticks: every tick a healer stays untagged is about seven hitpoints on Zuk. */
        int cost = Integer.MAX_VALUE;
        /** Lane column the first shot is sent from, and how many ticks from the start of the plan; -1 = it has none. */
        int firstTile = -1;
        int firstTick = -1;
    }

    private static final int HEALER_PLAN_HORIZON = 30;
    private static final int UNREACHED = 1000;

    /**
     * The order that tags the healers at {@code xs} soonest without leaving the shield, starting
     * {@code lead} ticks from now on lane column {@code startX} with the weapon ready in {@code ready}
     * more ticks: blowpipe where it reaches (2 ticks between shots), a bolt or the freeze spell otherwise (5).
     *
     * A shot is sent standing still, so its tile has to be one the shield still covers two ticks later
     * (what {@link #shieldGuard} asks while Zuk's timer is unknown), and it has to be within two tiles
     * per tick of the tile before. At most four healers and two weapons: every order is tried.
     */
    HealerPlan healerPlan(Track track, int lead, int startX, List<Integer> xs, int ready) {
        int slowReach = canTagBySpell() ? SPELL_RANGE : s.gear().rangedReach();
        int[] west = new int[HEALER_PLAN_HORIZON + 3];
        for (int t = 0; t < west.length; t++) {
            west[t] = shieldAfter(track, lead + t).x();
        }
        HealerPlan best = new HealerPlan();
        searchHealerPlan(xs, new ArrayList<>(), new ArrayList<>(), west, slowReach, ready, startX, 0, 0, 0, -1, -1, best);
        return best;
    }

    private void searchHealerPlan(List<Integer> left, List<Integer> order, List<Boolean> fast, int[] west, int slowReach,
                                  int ready, int pos, int posTick, int cost, int last, int firstTile, int firstTick, HealerPlan best) {
        if (cost >= best.cost) {
            return;
        }
        if (left.isEmpty()) {
            best.cost = cost;
            best.last = last;
            best.firstTile = firstTile;
            best.firstTick = firstTick;
            best.order = new int[order.size()];
            best.blowpipe = new boolean[order.size()];
            for (int i = 0; i < order.size(); i++) {
                best.order[i] = order.get(i);
                best.blowpipe[i] = fast.get(i);
            }
            return;
        }
        for (Integer x : left) {
            List<Integer> rest = new ArrayList<>(left);
            rest.remove(x);
            order.add(x);
            boolean reached = false;
            for (int weapon = build.useBlowpipe ? 0 : 1; weapon < 2; weapon++) {
                int reach = weapon == 0 ? BLOWPIPE_RANGE : slowReach;
                for (int t = ready; t <= HEALER_PLAN_HORIZON; t++) {
                    int tile = shotTile(west[t + 2], x, reach, pos, 2 * (t - posTick));
                    if (tile < 0) {
                        continue;
                    }
                    reached = true;
                    fast.add(weapon == 0);
                    boolean first = order.size() == 1;
                    searchHealerPlan(rest, order, fast, west, slowReach, t + (weapon == 0 ? BLOWPIPE_SPEED : SPELL_SPEED),
                            tile, t + 1, cost + t, Math.max(last, t), first ? tile : firstTile, first ? t : firstTick, best);
                    fast.remove(fast.size() - 1);
                    break;
                }
            }
            if (!reached) {
                fast.add(false);
                searchHealerPlan(rest, order, fast, west, slowReach, ready, pos, posTick, cost + UNREACHED, 99, firstTile, firstTick, best);
                fast.remove(fast.size() - 1);
            }
            order.remove(order.size() - 1);
        }
    }

    /** The lane column nearest {@code pos}, at most {@code walk} away, behind the shield at {@code west} and within {@code reach} of the healer at {@code x}; -1 = none. */
    private static int shotTile(int west, int x, int reach, int pos, int walk) {
        if (Arena.LANE_Y - Arena.ZUK_HEALER_Y > reach) {
            return -1;
        }
        int lo = Math.max(Math.max(west, LANE_MIN_X), Math.max(x - reach, pos - walk));
        int hi = Math.min(Math.min(west + SHIELD_WIDTH - 1, LANE_MAX_X), Math.min(x + reach, pos + walk));
        if (lo > hi) {
            return -1;
        }
        return Math.max(lo, Math.min(hi, pos));
    }


    /** True = leave this set mob alive for now: a mager on us under Protect from Magic, unless Zuk is being held anyway. */
    protected boolean zukSkips(SimMob mob) {
        return leaveMager && mob.type == InfernoNpc.MAGER && mob.onPlayer && !zukHeld;
    }

    /**
     * How far above a threshold the hold starts: the most one shot takes off Zuk, so that a shot fired
     * outside the band cannot carry Zuk across it. Diamond bolts: 38 is the most seen in 271 hits, and
     * more than half of them took over 15. A ruby proc takes up to 100.
     */
    private static final int MAX_HIT = 40;
    private static final int MAX_RUBY_HIT = 105;

    /** Zuk is not pushed below 240 while fewer ticks than this are left on the set timer. */
    private static final int HEALER_STALL_TIMER = 120;
    /** Sets sat out at 240 before pushing anyway, so slow set kills cannot stall the fight. */
    private static final int HEALER_STALL_MAX_SETS = 3;

    /**
     * Zuk is not pushed below 600 with less than this on the set timer. It freezes there and resumes
     * with 175 more below 480, when Jad spawns. A set takes 140-190 ticks to kill, which leaves 160-210;
     * crossing the last 40 hitpoints takes about 50 more, so Jad gets roughly 280-330 ticks to itself.
     * With less than this left after a set, the next set is sat out too.
     */
    private static final int JAD_STALL_TIMER = 150;
    private static final int JAD_STALL_MAX_SETS = 2;
    /** No ruby bolts at Zuk from here down to 600: a proc fired higher cannot carry Zuk past the hold band. */
    private static final int RUBY_ABOVE_HP = Arena.ZUK_PAUSE_HP + MAX_HIT + MAX_RUBY_HIT;

    private final Map<Integer, Integer> setsWaited = new HashMap<>();

    /** A set mob we are fighting or will have to: with the shield gone, one that never turned to us stays asleep. */
    private boolean zukSetAlive() {
        boolean shieldUp = shieldAlive();
        return concat(mobs(InfernoNpc.MAGER), mobs(InfernoNpc.RANGER)).stream().anyMatch(m -> m.hp > 0 && (shieldUp || m.onPlayer));
    }

    /** Diamond bolts at Zuk near 600, so the hold band there is one diamond hit wide, not one ruby proc. */
    @Override
    protected void chooseBolts(SimMob target) {
        super.chooseBolts(target);
        int hp = s.zuk() != null ? s.zuk().hp() : target.hp;
        if (plan.bolts == TickPlan.Bolts.RUBY && target.type == InfernoNpc.ZUK && hp <= RUBY_ABOVE_HP) {
            plan.bolts = TickPlan.Bolts.DIAMOND;
        }
    }

    private boolean holdZukNow(GameState.Zuk z) {
        int hp = z.hp();
        Integer band = null;
        int need = 0;
        int maxSets = 0;
        if (!z.hasPaused() && hp >= Arena.ZUK_PAUSE_HP && hp <= Arena.ZUK_PAUSE_HP + MAX_HIT) {
            band = Arena.ZUK_PAUSE_HP;
            need = JAD_STALL_TIMER;
            maxSets = JAD_STALL_MAX_SETS;
        } else if (!z.enraged() && hp >= Arena.ZUK_HEALER_HP && hp <= Arena.ZUK_HEALER_HP + MAX_HIT) {
            band = Arena.ZUK_HEALER_HP;
            need = HEALER_STALL_TIMER;
            maxSets = HEALER_STALL_MAX_SETS;
        }
        if (band == null) {
            holdingAt = null;
            return false;
        }
        if (band.equals(holdingAt) && z.setTimer() > lastSetTimer) {
            setsWaited.merge(band, 1, Integer::sum); // the timer wrapped: a set spawned while we held
            if (setsWaited.get(band) >= maxSets) {
                waitedFor.add(band);
            }
        }
        lastSetTimer = z.setTimer();
        // The set timer runs from the spawn, so the most that is ever left is 350 minus the kill time:
        // once the sets allowed for have been sat out, the push starts the moment the last one is dead.
        boolean enoughTime = z.setTimer() >= need || waitedFor.contains(band);
        if (enoughTime && !zukSetAlive()) {
            // Decided once: the timer keeps running during the push, and falling under the mark halfway
            // must not turn it back into a hold for another whole set.
            waitedFor.add(band);
            holdingAt = null;
            return false;
        }
        holdingAt = band;
        return true;
    }

    private static boolean inSpan(int x, int west) {
        return x >= west && x <= west + SHIELD_WIDTH - 1;
    }

    protected void followShield(SimMob target) {
        Tile here = s.player();
        GameState.Zuk z = s.zuk();
        if (z != null && z.shieldKnown()) {
            lastShieldX = z.shieldX();
        } else if (lastShieldX == null) {
            shoot(target);
            return;
        }
        // A destroyed shield slides on for its last ticks and then stays put; Zuk keeps aiming at it.
        boolean inRegion = z != null && z.shieldKnown() && (z.shieldAlive() || z.shieldDying());
        boolean dyingShield = inRegion && z.shieldDying();
        Track track = inRegion ? new Track(z.shieldX(), z.shieldEast(), z.shieldFrozen()) : new Track(lastShieldX, true, 1000);
        // Zuk judges on tick T our tile from the end of T-1 against the shield after its move in T,
        // so what we do now has to fit the span two ticks out.
        int s2 = shieldX(track, 2);
        int s3 = shieldX(track, 3);
        shieldWestNextTick = s2;
        if (dyingShield) {
            // It may stop on any of the next tiles: only the overlap of "stops" and "slides on" is safe.
            int now = z.shieldX();
            int overlapWest = Math.max(now, s2);
            int overlapEast = Math.min(now, s2) + SHIELD_WIDTH - 1;
            int mid = Math.round((overlapWest + overlapEast) / 2f);
            int step = Math.max(-2, Math.min(2, mid - here.x()));
            if (step != 0 || here.y() > SHIELD_MAX_Y) {
                plan.move(new Tile(here.x() + step, Math.min(here.y(), SHIELD_MAX_Y)));
            } else {
                plan.clearTarget();
            }
            return;
        }
        boolean safeToStand = here.y() <= SHIELD_MAX_Y && inSpan(here.x(), s2);
        boolean shotReady = target != null && s.attackDelay() <= 1;

        trail.add(here);
        if (trail.size() > 3) {
            trail.remove(0);
        }
        // Tagging comes first: an untagged healer heals Zuk for more than a tagged one's sparks cost us.
        List<SimMob> zukHealers = mobs(InfernoNpc.ZUK_HEALER).stream().filter(SimMob::alive).collect(Collectors.toUnmodifiableList());
        boolean allTagged = zukHealers.stream().allMatch(h -> h.onPlayer || h.tagInFlight);
        boolean sparks = allTagged && zukHealers.stream().anyMatch(h -> h.onPlayer);
        SimMob zuk = z == null ? null : z.zuk();
        boolean zukUp = zuk != null && zuk.alive();
        // Sparks still in the air after the last healer died count too.
        boolean airborne = allTagged && build.lowDps && sparkEvasion && !(sparksLanding(0).isEmpty() && sparksLanding(1).isEmpty());
        if (sparks || airborne) {
            if (build.lowDps && sparkEvasion && zukUp) {
                dodgeSparks(track, z);
            } else {
                weave(target, shotReady, s2, s3);
            }
            return;
        }
        if (zukUp && roam(track, z)) {
            return;
        }
        if (shotReady && safeToStand) {
            shoot(target);
            return;
        }

        // Keep to the leading part of the span: room to stand still for the next shot.
        int drift = Integer.signum(s3 - s2);
        int wanted = Math.min(LANE_MAX_X, Math.max(LANE_MIN_X, s3 + 2 + drift));
        int step = Math.max(-2, Math.min(2, wanted - here.x()));
        while (step != 0 && !inSpan(here.x() + step, s2)) {
            step -= Integer.signum(step);
        }
        if (!inSpan(here.x() + step, s2)) {
            // Not reachable in one tick: close the gap as fast as possible.
            int centre = Math.min(LANE_MAX_X, Math.max(LANE_MIN_X, s2 + 2));
            step = Math.max(-2, Math.min(2, centre - here.x()));
        }
        Tile dest = new Tile(here.x() + step, LANE_Y);
        if (!dest.equals(here)) {
            plan.move(dest);
        } else {
            shoot(target);
        }
    }

    /** Run energy (hundredths of a percent) below which the guard only counts on walking. */
    protected static final int GUARD_RUN_ENERGY = 2000;


    /** Last tick's attack: target, weapon and the tile it was sent from. */
    private int steadyIndex = -1;

    private boolean steadyBlowpipe;

    private Tile steadyTile;

    private Tile steadyTargetTile;

    /**
     * This tick's attack is the one already running from this tile. A click that was out of reach would
     * have walked us off it, so repeating it cannot move us.
     */
    private boolean steadyAttack(Tile here) {
        if (plan.moveTo != null || plan.target == null || plan.spell != null) {
            return false;
        }
        SimMob m = plan.target;
        // Only things that stand still; a Jad or a healer can walk out of reach.
        boolean stationary = m.type == InfernoNpc.ZUK || m.type == InfernoNpc.MAGER || m.type == InfernoNpc.RANGER;
        return stationary && m.index == steadyIndex && plan.blowpipe == steadyBlowpipe && here.equals(steadyTile)
                && m.at().equals(steadyTargetTile);
    }

    /** Zuk healers and set mobs just shot at: NPC index to the tick until which the shot counts as on its way. */
    private final Map<Integer, Integer> pendingTag = new HashMap<>();

    private static final int TAG_FLIGHT_TICKS = 4;

    /**
     * Projectiles carry no source in this client, so a healer or set mob just fired at counts as tagged
     * until the shot has had time to land. Without it the next shot goes to the same set mob again and
     * the other one is tagged a weapon cooldown later, on its own attack tick.
     */
    private void markPendingTags() {
        int now = s.tick();
        pendingTag.values().removeIf(until -> until < now);
        for (SimMob m : concat(mobs(InfernoNpc.ZUK_HEALER), mobs(InfernoNpc.MAGER), mobs(InfernoNpc.RANGER))) {
            if (pendingTag.containsKey(m.index)) {
                m.tagInFlight = true;
            }
        }
    }

    private void rememberAttack() {
        SimMob shot = plan.moveTo == null && s.attackDelay() <= 1 ? plan.target : null;
        if (shot != null && !shot.onPlayer) {
            if (shot.type == InfernoNpc.ZUK_HEALER) {
                pendingTag.put(shot.index, s.tick() + TAG_FLIGHT_TICKS);
            } else if ((shot.type == InfernoNpc.MAGER || shot.type == InfernoNpc.RANGER) && plan.spell == null) {
                // A spell may splash and is slow to land: it is not counted, so a dart or bolt follows it.
                int flight = plan.blowpipe ? DART_LANDS_IN : DART_LANDS_IN + (3 + gapFrom(s.player(), shot)) / 6;
                pendingTag.put(shot.index, s.tick() + flight);
            }
        }
        if (plan.moveTo == null && plan.target != null && plan.spell == null) {
            steadyIndex = plan.target.index;
            steadyBlowpipe = plan.blowpipe;
            steadyTile = s.player();
            steadyTargetTile = plan.target.at();
        } else {
            steadyIndex = -1;
            steadyTile = null;
        }
    }

    /**
     * Last word on every Zuk-wave plan while the shield stands: the tile the plan leaves us on must still
     * let us be behind the shield a tick early, at a pace we are sure to have. Otherwise the plan becomes a
     * move toward the span.
     *
     * Zuk judges the tile we stand on at the end of the tick before it fires, against the shield after its
     * move on the firing tick. While its timer is unknown, every tick counts.
     */
    protected void shieldGuard() {
        GameState.Zuk z = s.zuk();
        if (z == null || !z.shieldKnown() || !z.shieldAlive()) {
            return;
        }
        SimMob zuk = z.zuk();
        if (zuk == null || !zuk.alive()) {
            return;
        }
        Tile here = s.player();
        Track track = new Track(z.shieldX(), z.shieldEast(), z.shieldFrozen());
        int fireIn = z.fireIn();
        boolean timerKnown = fireIn >= 1;
        if (fireIn == 1) {
            fireIn += z.attackSpeed(); // the attack about to show was decided by where we stood last tick
        }
        int moves = timerKnown ? fireIn - 1 : 1;
        int west = shieldX(track, timerKnown ? fireIn : 2);

        boolean canRun = s.runEnergy() >= GUARD_RUN_ENERGY;
        int surePace = canRun && s.running() ? 2 : 1;
        Tile after = tileAfterPlan(here, canRun);
        int left = moves - 1; // counting moves still to come once this tick's is spent

        boolean deciding = timerKnown && left <= 0;
        boolean safe;
        if (left <= 0) {
            // The move that counts must be our own walk click, unless an attack is plainly already running here.
            safe = toSpan(after, west) == 0 && !(deciding && plan.moveTo == null && !steadyAttack(here));
        } else {
            // Covered a tick early, so the move that counts never has to cover ground.
            safe = (int) Math.ceil(toSpan(after, west) / (double) surePace) <= left - 1;
            if (safe && plan.moveTo == null && plan.target != null) {
                // An attack click may walk us instead. Assume a full step away from the span and make sure
                // the spare tick still brings us back.
                int dragPace = s.running() && s.runEnergy() > 0 ? 2 : 1;
                int depth = Math.min(here.x() - west, west + SHIELD_WIDTH - 1 - here.x());
                int worst = toSpan(here, west) > 0 || here.y() > SHIELD_MAX_Y ? toSpan(here, west) + dragPace : Math.max(0, dragPace - depth);
                safe = (int) Math.ceil(worst / (double) surePace) <= left;
            }
        }
        if (safe) {
            return;
        }
        Tile dest;
        if (toSpan(here, west) == 0 && left <= 0) {
            // Covered here. Still send a walk click on our own tile: an out-of-reach attack click would
            // move us on the one tick it matters.
            dest = here;
        } else {
            dest = new Tile(Math.min(west + SHIELD_WIDTH - 2, Math.max(west + 1, here.x())), Math.min(SHIELD_MAX_Y, Math.max(LANE_Y, here.y())));
        }
        plan.blowpipe = false;
        plan.special = false;
        if (s.runEnergy() > 0) {
            plan.run = Boolean.TRUE;
        }
        plan.move(dest);
        plan.task = dest.equals(here) ? "Zuk: holding behind the shield" : "Zuk: back behind the shield";
    }

    /** Where this tick's plan leaves us. */
    private Tile tileAfterPlan(Tile here, boolean canRun) {
        if (plan.moveTo == null) {
            return here;
        }
        boolean run = canRun && s.running() && !Boolean.FALSE.equals(plan.run);
        int pace = run ? 2 : 1;
        int dx = Math.max(-pace, Math.min(pace, plan.moveTo.x() - here.x()));
        int dy = Math.max(-pace, Math.min(pace, plan.moveTo.y() - here.y()));
        return new Tile(here.x() + dx, here.y() + dy);
    }

    /** Chebyshev distance from a tile to the shielded strip of a shield whose west tile is {@code west}. */
    protected int toSpan(Tile tile, int west) {
        int dx = Math.max(Math.max(west - tile.x(), 0), tile.x() - (west + SHIELD_WIDTH - 1));
        return Math.max(dx, Math.max(Math.max(0, tile.y() - SHIELD_MAX_Y), Math.max(0, LANE_Y - tile.y())));
    }

    /** Everything worth doing on the Zuk wave, most urgent first, in reach or not. */
    private List<ZukJob> zukJobs(GameState.Zuk z) {
        boolean shieldUp = shieldAlive();
        Predicate<SimMob> alive = m -> hittable(m) && m.alive();
        Predicate<SimMob> untagged = m -> alive.test(m) && !m.onPlayer && !m.tagInFlight;
        int reachMain = s.gear().rangedReach();
        int[] weapon = build.useBlowpipe ? new int[] {BLOWPIPE_RANGE, reachMain} : new int[] {reachMain};
        int[] anyHit = weapon;
        if (canTagBySpell()) {
            anyHit = Arrays.copyOf(weapon, weapon.length + 1);
            anyHit[weapon.length] = SPELL_RANGE;
        }
        List<SimMob> rangers = mobs(InfernoNpc.RANGER);
        List<SimMob> magers = mobs(InfernoNpc.MAGER);
        List<SimMob> jads = mobs(InfernoNpc.JAD);
        List<SimMob> zukHealers = mobs(InfernoNpc.ZUK_HEALER);
        List<ZukJob> jobs = new ArrayList<>();
        final int[] hits = anyHit;
        // Untagged healers, in the order that gets all of them tagged soonest from behind the shield
        // (see healerPlan). Without a shield to plan around: in reach first, then the nearest.
        final Tile from = s.player();
        List<SimMob> open = zukHealers.stream().filter(untagged).collect(Collectors.toList());
        Track track = z.shieldKnown() && z.shieldAlive() ? new Track(z.shieldX(), z.shieldEast(), z.shieldFrozen()) : null;
        if (track != null && !open.isEmpty() && open.size() <= Arena.ZUK_HEALER_X.length) {
            List<Integer> xs = open.stream().map(m -> m.x).collect(Collectors.toList());
            HealerPlan best = healerPlan(track, 0, from.x(), xs, Math.max(0, s.attackDelay() - 1));
            for (int i = 0; i < best.order.length; i++) {
                final int x = best.order[i];
                SimMob m = open.stream().filter(h -> h.x == x).findFirst().orElse(null);
                if (m == null) {
                    continue;
                }
                if (i == 0 && best.firstTile >= 0) {
                    // The next shot goes out from the column the plan picked: the one the shield still
                    // covers when the weapon is back, and with the weapon the plan counted on (a
                    // two-tick dart is not swapped for a bolt or a spell because one reaches from here).
                    final int column = best.firstTile;
                    final SimMob healer = m;
                    int[] with = best.blowpipe[0] ? new int[] {BLOWPIPE_RANGE} : Arrays.copyOfRange(hits, build.useBlowpipe ? 1 : 0, hits.length);
                    jobs.add(new ZukJob(m, with, (tile, reach) -> tile.x() == column && tile.y() == LANE_Y
                            && los.playerSeesMob(tile, healer, healer.at(), reach)));
                }
                jobs.add(job(m, hits));
            }
        } else {
            final boolean east = z.shieldEast();
            open.stream()
                    .sorted(Comparator.comparingInt(m -> firstReach(job(m, hits), from) != null
                            ? (east ? m.x : LANE_MAX_X - m.x)
                            : 100 + gapFrom(from, m)))
                    .forEach(m -> jobs.add(job(m, hits)));
        }
        if (shieldUp) {
            // Whatever is hitting the shield, hardest hitter first.
            concat(jads, magers, rangers).stream().filter(untagged).forEach(m -> jobs.add(job(m, hits)));
        }
        // Healers on us: in reach first, then the most damaged, then the middle pair.
        zukHealers.stream()
                .filter(m -> alive.test(m) && (m.onPlayer || m.tagInFlight) && m.hp > 0)
                .sorted(Comparator.comparingInt(m -> (firstReach(job(m, hits), from) != null ? 0 : 5000) + healerOrder(m)))
                .forEach(m -> jobs.add(job(m, hits)));
        healingHealers().forEach(m -> jobs.add(job(m, hits)));
        // Whatever dies soonest. With the shield gone, only what is actually on us.
        concat(rangers, magers, jads).stream()
                .filter(m -> alive.test(m) && m.age <= 0 && m.hp > 0 && (shieldUp || m.onPlayer) && !zukSkips(m))
                .sorted(Comparator.comparingDouble(m -> killRank(m, jads)))
                .forEach(m -> jobs.add(job(m, weapon)));
        // A set is about to spawn: be where both spawn tiles are in reach.
        if (shieldUp && !z.timerPaused() && z.setTimer() <= 14) {
            jobs.add(new ZukJob(null, weapon, (tile, reach) ->
                    los.playerSeesMob(tile, 4, SET_MAGER, reach) && los.playerSeesMob(tile, 3, SET_RANGER, reach)));
        }
        SimMob zuk = z.zuk();
        if (zuk != null && alive.test(zuk) && !holdZuk(z)) {
            final SimMob boss = zuk;
            jobs.add(new ZukJob(zuk, new int[] {reachMain},
                    (tile, reach) -> zukShootableFrom(tile, boss) && los.playerSeesMob(tile, boss, boss.at(), reach)));
        }
        return jobs;
    }

    private ZukJob job(SimMob mob, int[] reaches) {
        return new ZukJob(mob, reaches, (tile, reach) -> los.playerSeesMob(tile, mob, mob.at(), reach));
    }

    private static Integer firstReach(ZukJob job, Tile tile) {
        for (int r : job.reaches()) {
            if (job.sees().test(tile, r)) {
                return r;
            }
        }
        return null;
    }

    private List<SimMob> meleeThreats() {
        return concat(mobs(InfernoNpc.JAD), mobs(InfernoNpc.MAGER), mobs(InfernoNpc.RANGER));
    }

    /**
     * Leaving the shield between Zuk's attacks: take the most urgent job that can be done from a tile we
     * can reach, shoot from, and still get back from with a tick to spare. False = nothing to do out there.
     */
    protected boolean roam(Track track, GameState.Zuk z) {
        if (!build.lowDps || !leaveShield) {
            return false;
        }
        Tile here = s.player();
        Deadline d = deadline(track, z);
        boolean outside = toSpan(here, d.west) > 0;
        if (back(here, d.west, d.pace) + d.spare >= d.moves) {
            return outside && runBack(here, d.west, d.moves, d.spare);
        }

        List<SimMob> melee = meleeThreats();
        List<ZukJob> jobs = zukJobs(z);
        ZukJob pull = pullInReach(jobs, here);
        if (pull != null && back(here, d.west, d.pace) + d.spare <= d.moves - 1) {
            return doFromHere(pull, firstReach(pull, here), d, outside);
        }
        for (ZukJob job : jobs.subList(0, Math.min(10, jobs.size()))) {
            Integer reachHere = firstReach(job, here);
            if (reachHere != null && back(here, d.west, d.pace) + d.spare <= d.moves - 1) {
                return doFromHere(job, reachHere, d, outside);
            }
            Tile best = tripTile(job, d, melee);
            if (best != null) {
                // Walk out when the weapon would not be ready on arrival anyway.
                int steps = best.chebyshev(here);
                if (build.economy && steps > 1 && s.attackDelay() >= steps
                        && steps + 1 + back(best, d.west, d.pace) + d.spare <= d.moves) {
                    plan.run = false;
                }
                plan.move(best);
                return true;
            }
        }
        return outside && runBack(here, d.west, d.moves, d.spare);
    }

    /**
     * The set mob to pull from where we stand when the one the order asks for first is out of reach and
     * the weapon is ready: walking to the first while the other hits the shield costs more than the
     * order is worth, most of all with a weapon that takes five ticks to come back. Null = keep the order.
     */
    private ZukJob pullInReach(List<ZukJob> jobs, Tile here) {
        if (s.attackDelay() > 1 || jobs.isEmpty()) {
            return null;
        }
        SimMob first = jobs.get(0).mob();
        if (first == null || !untaggedSetMob(first) || firstReach(jobs.get(0), here) != null) {
            return null;
        }
        for (ZukJob job : jobs) {
            SimMob mob = job.mob();
            if (mob != null && mob != first && untaggedSetMob(mob) && firstReach(job, here) != null) {
                return job;
            }
        }
        return null;
    }

    /** What Zuk's next attack that we can still act on leaves us: moves, pace, and where the shield will be. */
    private static final class Deadline {
        /** Our moves, this tick's included, before the tile that counts. */
        final int moves;
        /** The shield's west tile on the tick Zuk fires. */
        final int west;
        /** Tiles per move the shield guard will also count on. */
        final int pace;
        final int spare = 1;

        Deadline(int moves, int west, int pace) {
            this.moves = moves;
            this.west = west;
            this.pace = pace;
        }
    }

    private Deadline deadline(Track track, GameState.Zuk z) {
        int fireIn = Math.max(1, z.fireIn());
        if (fireIn == 1) {
            fireIn += z.attackSpeed(); // the coming attack was decided by where we stood last tick
        }
        return new Deadline(fireIn - 1, shieldX(track, fireIn), pace(GUARD_RUN_ENERGY));
    }

    /** The job can be done from where we stand and there is time: shoot, wait for the spawn, or start back. */
    private boolean doFromHere(ZukJob job, int reach, Deadline d, boolean outside) {
        Tile here = s.player();
        SimMob mob = job.mob();
        if (mob == null) {
            plan.clearTarget();
            return true;
        }
        // No shot left in this trip: start back now at a walk.
        int canStand = d.moves - 1 - back(here, d.west, d.pace) - d.spare;
        if (build.economy && outside && s.attackDelay() - 1 > canStand) {
            return runBack(here, d.west, d.moves, d.spare);
        }
        barrageTag = reach == SPELL_RANGE ? mob : null;
        shoot(mob);
        return true;
    }

    /** The cheapest tile to do {@code job} from that still leaves time to shoot and get back, or null. */
    private Tile tripTile(ZukJob job, Deadline d, List<SimMob> melee) {
        Tile here = s.player();
        Tile best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (int i = 0; i < job.reaches().length; i++) {
            int reach = job.reaches()[i];
            for (int x = LANE_MIN_X; x <= LANE_MAX_X; x++) {
                for (int y = LANE_Y; y <= LANE_Y + 14; y++) {
                    Tile tile = new Tile(x, y);
                    int out = (int) Math.ceil(tile.chebyshev(here) / (double) d.pace);
                    int home = back(tile, d.west, d.pace);
                    if (out + 1 + home + d.spare > d.moves) {
                        continue;
                    }
                    double cost = out + home + i * 0.5; // earlier entries in reaches are the better weapon
                    if (cost >= bestCost || !los.isWalkable(tile)) {
                        continue;
                    }
                    if (melee.stream().anyMatch(m -> gapFrom(tile, m) < 2) || !job.sees().test(tile, reach)) {
                        continue;
                    }
                    best = tile;
                    bestCost = cost;
                }
            }
        }
        return best;
    }

    private int back(Tile tile, int west, int pace) {
        return (int) Math.ceil(toSpan(tile, west) / (double) pace);
    }

    private boolean runBack(Tile here, int west, int moves, int spare) {
        Tile dest = new Tile(
                Math.min(west + SHIELD_WIDTH - 1, Math.max(west, here.x())),
                Math.min(SHIELD_MAX_Y, Math.max(LANE_Y, here.y())));
        // Walk when walking still arrives with the tick to spare.
        if (build.economy && toSpan(here, west) + spare <= moves) {
            plan.run = false;
        }
        plan.move(dest);
        return true;
    }

    /** Sparks whose blast is checked against the tile we end the tick {@code ahead} ticks from now on. */
    protected List<GameState.Spark> sparksLanding(int ahead) {
        int tick = s.tick() + 1 + ahead + SPARK_JUDGED_EARLY;
        List<GameState.Spark> out = new ArrayList<>();
        for (GameState.Spark spark : s.sparks()) {
            if (spark.landTick() == tick) {
                out.add(spark);
            }
        }
        return out;
    }

    /** A spark's 3x3 blast is judged one tick before its projectile lands. */
    protected static final int SPARK_JUDGED_EARLY = 1;

    private static boolean blast(Tile tile, List<GameState.Spark> list) {
        for (GameState.Spark sp : list) {
            if (Math.abs(tile.x() - sp.x()) <= 1 && Math.abs(tile.y() - sp.y()) <= 1) {
                return true;
            }
        }
        return false;
    }

    /**
     * Spark phase for slow builds. Sparks land on rows 14-17 within 5 columns of their healer, so the
     * healers are fought from where no spark in the air will be checked, dipping under the shield in time.
     */
    protected void dodgeSparks(Track track, GameState.Zuk z) {
        Tile here = s.player();
        Deadline d = deadline(track, z);
        SparkStep step = new SparkStep(d);
        // Ending up on the side the shield is heading to leaves ticks to stand and shoot; trailing it leaves none.
        step.leadWest = shieldX(track, d.moves + 1 + z.attackSpeed());
        step.landing = List.of(sparksLanding(0), sparksLanding(1));
        step.healers = mobs(InfernoNpc.ZUK_HEALER).stream().filter(h -> h.onPlayer).collect(Collectors.toUnmodifiableList());
        step.melee = meleeThreats();
        step.focus = zukJobs(z).stream().filter(j -> j.mob() != null).findFirst().orElse(null);
        step.shotReady = s.attackDelay() <= 1;

        Tile best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (int dx = -d.pace; dx <= d.pace; dx++) {
            for (int dy = -d.pace; dy <= d.pace; dy++) {
                Tile tile = here.plus(dx, dy);
                double first = sparkCost(step, tile, here, 0);
                if (Double.isInfinite(first)) {
                    continue;
                }
                // One move further: those sparks are already in the air, so leave a clean tile for the next move.
                double cost = first + 0.8 * Math.min(cheapestMoveFrom(step, tile), 5000);
                if (cost < bestCost) {
                    bestCost = cost;
                    best = tile;
                }
            }
        }
        if (best == null) {
            // Nothing keeps us on time: straight back under the shield.
            plan.move(new Tile(Math.min(d.west + SHIELD_WIDTH - 1, Math.max(d.west, here.x())),
                    Math.min(SHIELD_MAX_Y, Math.max(LANE_Y, here.y()))));
            return;
        }
        if (!best.equals(here)) {
            plan.move(best);
            return;
        }
        ZukJob focus = step.focus;
        if (focus == null || firstReach(focus, here) == null) {
            plan.clearTarget();
            return;
        }
        // Weapon if it reaches from here, a spell otherwise.
        SimMob mob = focus.mob();
        barrageTag = los.playerSeesMob(here, mob, mob.at(), s.gear().rangedReach()) ? null : mob;
        shoot(mob);
    }

    /** Everything the price of a spark-phase tile depends on, fixed for the tick. */
    private static final class SparkStep {
        final Deadline deadline;
        /** The shield's west tile for the attack after the coming one. */
        int leadWest;
        /** Sparks checked after this tick's move and after the next one. */
        List<List<GameState.Spark>> landing;
        List<SimMob> healers;
        List<SimMob> melee;
        ZukJob focus;
        boolean shotReady;

        SparkStep(Deadline deadline) {
            this.deadline = deadline;
        }
    }

    private double cheapestMoveFrom(SparkStep step, Tile from) {
        int pace = step.deadline.pace;
        double cheapest = Double.POSITIVE_INFINITY;
        for (int dx = -pace; dx <= pace && cheapest > 0; dx++) {
            for (int dy = -pace; dy <= pace; dy++) {
                cheapest = Math.min(cheapest, sparkCost(step, from.plus(dx, dy), from, 1));
            }
        }
        return cheapest;
    }

    /** What a tick on a row sparks can reach costs, per healer that has the tile in its box. */
    private static final double LANE_BOX_COST = 14;

    /** Per tile short of the safe span of the attack after the coming one. */
    private static final double SPARK_LEAD_WEIGHT = 6;

    /** Cost of ending a tick on {@code tile}. {@code k} = 0 for this tick's move, 1 for the one after it. */
    private double sparkCost(SparkStep step, Tile tile, Tile from, int k) {
        Deadline d = step.deadline;
        boolean stay = tile.equals(from);
        if (!Los.inArena(tile) || tile.y() < LANE_Y || (!stay && !los.isWalkable(tile))) {
            return Double.POSITIVE_INFINITY;
        }
        // left = moves still to come after this one.
        int left = d.moves - 1 - k;
        if (left == 0 && toSpan(tile, d.west) > 0) {
            return Double.POSITIVE_INFINITY;
        }
        if (left > 0 && back(tile, d.west, d.pace) + d.spare > left) {
            return Double.POSITIVE_INFINITY;
        }
        double cost = stay ? 0 : 2;
        if (blast(tile, step.landing.get(k))) {
            cost += 1000;
        }
        int boxes = 0;
        for (SimMob h : step.healers) {
            if (tile.x() >= h.x - 6 && tile.x() <= h.x + 6) {
                boxes++;
            }
        }
        // The blast reaches one row past the last spark row; the row after that is never hit.
        int row = tile.y();
        cost += (row <= Arena.SPARK_MAX_Y ? LANE_BOX_COST : row == Arena.SPARK_MAX_Y + 1 ? LANE_BOX_COST * 0.6 : 0) * boxes;
        if (step.melee.stream().anyMatch(m -> gapFrom(tile, m) < 2)) {
            cost += 500;
        }
        Tile inLane = new Tile(tile.x(), Math.min(SHIELD_MAX_Y, Math.max(LANE_Y, row)));
        cost += SPARK_LEAD_WEIGHT * Math.min(8, toSpan(inLane, step.leadWest));
        ZukJob focus = step.focus;
        if (focus != null && focus.mob() != null) {
            if (firstReach(focus, tile) == null) {
                cost += 20 + 4 * gapFrom(tile, focus.mob());
            } else if (k == 0 && stay && step.shotReady) {
                cost -= 30; // the shot is on: do not walk away from it
            }
        }
        cost += 1.5 * Math.max(Math.max(d.west - tile.x(), 0), tile.x() - (d.west + SHIELD_WIDTH - 1));
        return cost;
    }

    private static boolean far(Tile a, Tile b) {
        return b == null || a.chebyshev(b) >= 2;
    }

    /**
     * Movement while sparks are falling (fast builds). {@code trail} holds our tiles of the last three
     * ticks, oldest first.
     */
    protected void weave(SimMob target, boolean shotReady, int s2, int s3) {
        Tile here = s.player();
        Tile threeAgo = trail.size() >= 3 ? trail.get(0) : null;
        Tile twoAgo = trail.size() >= 2 ? trail.get(1) : null;

        if (shotReady && inSpan(here.x(), s2) && here.y() <= SHIELD_MAX_Y && far(here, threeAgo)) {
            shoot(target);
            return;
        }
        int lead = s3 + 2 + Integer.signum(s3 - s2);
        Tile best = null;
        int bestScore = Integer.MIN_VALUE;
        for (int dx = -2; dx <= 2; dx++) {
            for (int y = LANE_Y; y <= SHIELD_MAX_Y; y++) {
                Tile tile = new Tile(here.x() + dx, y);
                if (tile.x() < LANE_MIN_X || tile.x() > LANE_MAX_X || !inSpan(tile.x(), s2) || Math.abs(y - here.y()) > 2 || tile.equals(here)) {
                    continue;
                }
                int score = 0;
                if (far(tile, threeAgo)) {
                    score += 100; // dodges the spark landing next
                }
                if (far(tile, twoAgo)) {
                    score += 20; // and keeps the following ones dodgeable
                }
                if (far(tile, here)) {
                    score += 10;
                }
                score -= Math.abs(tile.x() - lead);
                if (score > bestScore) {
                    bestScore = score;
                    best = tile;
                }
            }
        }
        if (best != null) {
            plan.move(best);
        } else if (build.lowDps && (!inSpan(here.x(), s2) || here.y() > SHIELD_MAX_Y)) {
            // More than a step outside the shield: get back under it first.
            plan.move(new Tile(Math.min(s2 + SHIELD_WIDTH - 1, Math.max(s2, here.x())), Math.min(SHIELD_MAX_Y, here.y())));
        } else {
            shoot(target);
        }
    }
}
