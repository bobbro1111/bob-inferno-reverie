package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.state.GameState;
import dev.reverie.api.Unobfuscated;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Predicts what each mob does on the coming tick. Every mob moves and attacks before the player moves,
 * so an attack in tick N + 1 depends only on the positions at the end of tick N.
 */
public final class Threats {

    public enum Kind {
        @Unobfuscated
        ATTACK,
        @Unobfuscated
        SCAN
    }

    /**
     * A monster already sitting at "ready" with line of sight attacks on any given tick only 1-5% of the
     * time (one whose cooldown just ran out: 73-93%), so its vote for the overhead is scaled down.
     */
    public static final double IDLE_WEIGHT = 0.15;

    public static final class Threat {
        public final SimMob mob;
        public final Kind kind;
        /** Styles the attack can use; more than one means the server rolls a coin. */
        public final List<Style> styles;
        public final int maxHit;
        /** False when the prediction rests on a movement step that could only be approximated. */
        public final boolean certain;
        /** How much this prediction counts when overheads compete: 1 for a cooldown that runs out now, far less for an idle monster. */
        public final double weight;

        Threat(SimMob mob, Kind kind, List<Style> styles, int maxHit, boolean certain) {
            this(mob, kind, styles, maxHit, certain, mob.attackDelay);
        }

        Threat(SimMob mob, Kind kind, List<Style> styles, int maxHit, boolean certain, int attackDelay) {
            this.weight = (certain ? 1 : 0.5) * (attackDelay <= 0 ? IDLE_WEIGHT : 1);
            this.mob = mob;
            this.kind = kind;
            this.styles = styles;
            this.maxHit = maxHit;
            this.certain = certain;
        }
    }

    public static final class ProjectionInput {
        private final List<Los.ProjMob> mobs;
        private final List<Los.Corpse> corpses;

        public ProjectionInput(List<Los.ProjMob> mobs, List<Los.Corpse> corpses) {
            this.mobs = mobs;
            this.corpses = corpses;
        }

        public List<Los.ProjMob> mobs() {
            return mobs;
        }

        public List<Los.Corpse> corpses() {
            return corpses;
        }
    }

    private final Los los;
    /** Mob index -> the last tick the player stood under it. Such a mob was not idle by choice. */
    private final Map<Integer, Integer> lastUnder = new HashMap<>();

    public Threats(Los los) {
        this.los = los;
    }

    /** Mobs hunting the player: alive, on us, and of a kind this predictor handles. */
    public static List<SimMob> hostileMobs(GameState state) {
        List<SimMob> out = new ArrayList<>();
        for (SimMob mob : state.mobs()) {
            if (mob.onPlayer && mob.alive() && mob.type.handled()) {
                out.add(mob);
            }
        }
        return out;
    }

    private static final class Sight {
        private final boolean before;
        private final boolean after;
        private final boolean under;
        private final Tile location;
        private final boolean certain;
        private final boolean maybeAdjacent;

        Sight(boolean before, boolean after, boolean under, Tile location, boolean certain, boolean maybeAdjacent) {
            this.before = before;
            this.after = after;
            this.under = under;
            this.location = location;
            this.certain = certain;
            this.maybeAdjacent = maybeAdjacent;
        }

        public boolean before() {
            return before;
        }

        public boolean after() {
            return after;
        }

        public boolean under() {
            return under;
        }

        public Tile location() {
            return location;
        }

        public boolean certain() {
            return certain;
        }

        public boolean maybeAdjacent() {
            return maybeAdjacent;
        }
    }

    private Sight sightNextTick(GameState state, SimMob mob) {
        Tile tile = state.player();
        Tile here = mob.at();
        boolean before = los.mobSeesTile(mob, here, tile);
        boolean underNow = Los.isUnder(mob.size, here, tile);
        boolean digging = mob.digTime > 0;
        boolean canMove = !before && mob.frozen <= 0 && mob.stunned <= 0 && mob.attackDelay <= mob.speed && !digging;
        if (!canMove) {
            return new Sight(before, before, underNow, here, !digging, false);
        }
        if (underNow) {
            // The player is under the mob: it shuffles one tile in a random direction, then may attack.
            return new Sight(before, true, false, here, false, true);
        }
        // Once with every other mob where it is now, once with the ones that step first already gone.
        Tile fixed = walk(mob, here, tile, null);
        Tile cleared = walk(mob, here, tile, los.mobsThatMoveFirst(mob, tile));
        boolean fixedSees = los.mobSeesTile(mob, fixed, tile) && !Los.isUnder(mob.size, fixed, tile);
        boolean clearedSees = los.mobSeesTile(mob, cleared, tile) && !Los.isUnder(mob.size, cleared, tile);
        if (fixed.equals(cleared)) {
            return new Sight(before, fixedSees, Los.isUnder(mob.size, fixed, tile), fixed, true, false);
        }
        Tile worst = clearedSees ? cleared : fixed;
        return new Sight(before, fixedSees || clearedSees, false, worst, false, false);
    }

    private Tile walk(SimMob mob, Tile from, Tile tile, Set<SimMob> ignore) {
        if (los.mobSeesTile(mob, from, tile)) {
            return from;
        }
        Tile next = los.nextMobStep(mob, from, tile, ignore);
        return next == null ? from : next;
    }

    private static List<Style> withMeleeMix(SimMob mob, Sight sight, Tile player, List<Style> styles) {
        boolean adjacent = sight.maybeAdjacent() || Los.inMeleeRing(mob.size, sight.location(), player);
        if (mob.type.mixesMelee() && adjacent && !styles.contains(Style.MELEE)) {
            List<Style> mixed = new ArrayList<>(styles);
            mixed.add(Style.MELEE);
            return mixed;
        }
        return styles;
    }

    private static List<Style> blobStyles(SimMob blob) {
        if (blob.scanned == Style.MAGIC) {
            return List.of(Style.RANGE);
        }
        if (blob.scanned == Style.RANGE) {
            return List.of(Style.MAGIC);
        }
        return List.of(Style.MAGIC, Style.RANGE);
    }

    public List<Threat> predict(GameState state) {
        List<Threat> threats = new ArrayList<>();
        Tile player = state.player();
        int tick = state.tick();
        lastUnder.values().removeIf(t -> t > tick || t < tick - 4);
        for (SimMob mob : hostileMobs(state)) {
            boolean stoodUnder = lastUnder.getOrDefault(mob.index, Integer.MIN_VALUE) >= tick - 1;
            if (Los.isUnder(mob.size, mob.at(), player)) {
                lastUnder.put(mob.index, tick);
            }
            if (mob.age > 1) {
                continue; // still in its spawn delay
            }
            Sight sight = sightNextTick(state, mob);
            boolean ready = mob.attackDelay - 1 <= 0;

            if (mob.type == InfernoNpc.BLOB) {
                if (mob.stunned > 0) {
                    continue;
                }
                if (mob.phaseUnknown) {
                    // No schedule: it may attack on any tick it sees us. Half weight, so a certain attack still decides.
                    if (sight.after()) {
                        threats.add(new Threat(mob, Kind.ATTACK, withMeleeMix(mob, sight, player, blobStyles(mob)), mob.maxHit, false, 1));
                    }
                    continue;
                }
                // A pending attack fires unless the blob's own step gives it fresh line of sight (then it rescans).
                boolean rescans = sight.after() && !sight.before() && sight.certain();
                if (mob.scanPending && ready && !rescans) {
                    threats.add(new Threat(mob, Kind.ATTACK, withMeleeMix(mob, sight, player, blobStyles(mob)), mob.maxHit, sight.certain()));
                } else if (sight.after() && (!sight.before() || (!mob.scanPending && ready))) {
                    threats.add(new Threat(mob, Kind.SCAN, List.of(), mob.maxHit, sight.certain()));
                }
                continue;
            }

            boolean frozenBlocks = !Los.FROZEN_MAGER_ATTACKS && mob.type == InfernoNpc.MAGER && mob.frozen > 0;
            if (mob.stunned <= 0 && !frozenBlocks && ready && sight.after() && !sight.under() && mob.type.style != null) {
                // "Ready for a while" means "probably will not attack" only if it could already attack us.
                // One that only now gets line of sight, or that we stood under until now, attacks at once.
                int delay = sight.before() && !stoodUnder ? mob.attackDelay : 1;
                threats.add(new Threat(mob, Kind.ATTACK, withMeleeMix(mob, sight, player, List.of(mob.type.style)), mob.maxHit, sight.certain(), delay));
            }
        }

        // Second opinion: step every mob once, in order. Anything the per-mob rules missed is a possible attack.
        ProjectionInput input = projectionInput(state);
        Los.Projection projection = los.projectMobs(input.mobs(), List.of(player), 1, input.corpses());
        for (Los.ProjAttack attack : projection.attacks) {
            Los.ProjMob projected = input.mobs().get(attack.index());
            SimMob mob = projected.mob;
            if (mob == null || threats.stream().anyMatch(t -> t.mob == mob && t.kind == Kind.ATTACK)) {
                continue;
            }
            List<Style> styles = new ArrayList<>(attack.style() == Los.ProjStyle.BLOB ? blobStyles(mob) : List.of(toStyle(attack.style())));
            if (attack.coinFlip() && !styles.contains(Style.MELEE)) {
                styles.add(Style.MELEE);
            }
            threats.add(new Threat(mob, Kind.ATTACK, styles, projected.maxHit, false));
        }
        return threats;
    }

    private static Style toStyle(Los.ProjStyle style) {
        switch (style) {
            case MAGIC:
                return Style.MAGIC;
            case RANGE:
                return Style.RANGE;
            default:
                return Style.MELEE;
        }
    }

    private static Los.ProjStyle toProj(Style style) {
        switch (style) {
            case MAGIC:
                return Los.ProjStyle.MAGIC;
            case RANGE:
                return Los.ProjStyle.RANGE;
            case MELEE:
                return Los.ProjStyle.MELEE;
            default:
                throw new IllegalArgumentException("style " + style);
        }
    }

    /** Ticks until a mob that already has line of sight attacks, if nobody moves; -1 when it cannot be known. */
    public int ticksUntilAttack(GameState state, SimMob mob) {
        if (!los.mobSeesTile(mob, mob.at(), state.player()) || mob.stunned > 1 || mob.type == InfernoNpc.BLOB) {
            return -1;
        }
        return Math.max(1, mob.attackDelay);
    }

    /** Everything that can hurt the player over the next ticks, in step order, including the bloblets of every dying blob. */
    public ProjectionInput projectionInput(GameState state) {
        List<Los.ProjMob> mobs = new ArrayList<>();
        for (SimMob mob : hostileMobs(state)) {
            Los.ProjMob p = new Los.ProjMob();
            p.mob = mob;
            p.type = mob.type;
            p.style = mob.type == InfernoNpc.BLOB ? Los.ProjStyle.BLOB : toProj(mob.type.style);
            p.maxHit = mob.maxHit;
            p.size = mob.size;
            p.range = mob.range;
            p.speed = mob.speed;
            p.at = mob.at();
            p.delay = mob.attackDelay;
            p.stunned = mob.stunned;
            p.frozen = Math.max(mob.frozen, mob.digTime);
            p.spawnIn = Math.max(0, mob.age);
            p.scan = mob.type == InfernoNpc.BLOB && mob.scanPending;
            p.mixesMelee = mob.type.mixesMelee();
            mobs.add(p);
        }
        List<Los.Corpse> corpses = new ArrayList<>();
        for (SimMob mob : state.mobs()) {
            if (mob.dying <= 0 || mob.type == InfernoNpc.PILLAR || mob.type == InfernoNpc.PILLAR_DYING) {
                continue;
            }
            if (mob.type.consumesSpace()) {
                corpses.add(new Los.Corpse(mob.at(), mob.size, mob.dying));
            }
            if (mob.type == InfernoNpc.BLOB) {
                mobs.add(bloblet(mob, InfernoNpc.BLOBLET_MELEE, 0, 0));
                mobs.add(bloblet(mob, InfernoNpc.BLOBLET_RANGE, 1, -1));
                mobs.add(bloblet(mob, InfernoNpc.BLOBLET_MAGE, 2, -2));
            }
        }
        return new ProjectionInput(mobs, corpses);
    }

    private static Los.ProjMob bloblet(SimMob blob, InfernoNpc type, int dx, int dy) {
        Los.ProjMob p = new Los.ProjMob();
        p.mob = null;
        p.type = type;
        p.style = toProj(type.style);
        p.maxHit = type.maxHit;
        p.size = 1;
        p.range = type.range;
        p.speed = 4;
        p.at = new Tile(blob.x + dx, blob.y + dy);
        p.delay = 4;
        p.stunned = 1;
        p.frozen = 0;
        p.spawnIn = blob.dying;
        p.scan = false;
        p.mixesMelee = false;
        return p;
    }
}
