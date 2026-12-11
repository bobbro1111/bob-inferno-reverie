package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.Style;
import com.bob.plugins.Inferno.state.GameState;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Overhead for the coming tick. One overhead covers one style: with several attacks on one tick it
 * covers the largest expected hit; on a blob's scan tick it shows what makes the blob copy the monster
 * due on its attack tick.
 */
public final class PrayerPlanner {

    public static final class Decision {
        public Style overhead;
        public List<Threats.Threat> threats = List.of();
        /** Mobs whose attack this tick cannot be covered because another style had priority. */
        public List<SimMob> uncovered = new ArrayList<>();
        /** Mobs whose style this tick is a coin flip. */
        public List<SimMob> coinFlips = new ArrayList<>();
        public String reason = "idle";

        public List<Style> stylesOf(SimMob mob) {
            for (Threats.Threat t : threats) {
                if (t.mob == mob && t.kind == Threats.Kind.ATTACK) {
                    return t.styles;
                }
            }
            return null;
        }
    }

    private static final int BLOB_ATTACK_IN = 4; // the scan happens next tick, the attack 3 ticks after that

    private final Threats threats;
    private List<Threats.Threat> lastThreats = List.of();
    /** Overhead shown to a blob when nothing else constrains the choice. */
    private static final Style DEFAULT_SCAN_OVERHEAD = Style.RANGE;

    public PrayerPlanner(Threats threats) {
        this.threats = threats;
    }

    public Decision decide(GameState state) {
        Decision d = new Decision();
        d.threats = threats.predict(state);
        lastThreats = d.threats;
        List<Threats.Threat> attacks = new ArrayList<>();
        List<Threats.Threat> scans = new ArrayList<>();
        for (Threats.Threat t : d.threats) {
            (t.kind == Threats.Kind.ATTACK ? attacks : scans).add(t);
        }
        for (Threats.Threat t : attacks) {
            if (t.styles.size() > 1) {
                d.coinFlips.add(t.mob);
            }
        }

        if (!attacks.isEmpty()) {
            // Expected damage prevented per style, each prediction counted by its weight.
            Map<Style, Double> value = new EnumMap<>(Style.class);
            for (Style s : Style.values()) {
                value.put(s, 0.0);
            }
            for (Threats.Threat t : attacks) {
                for (Style s : t.styles) {
                    value.merge(s, ((double) t.maxHit / t.styles.size()) * t.weight, Double::sum);
                }
            }
            Style overhead = Style.MAGIC;
            for (Style s : Style.values()) {
                if (value.get(s) > value.get(overhead)) {
                    overhead = s;
                }
            }
            if (!scans.isEmpty()) {
                overhead = scanAheadOverhead(state, value, scans, overhead);
            }
            for (Threats.Threat t : attacks) {
                if (t.styles.size() == 1 && t.styles.get(0) != overhead) {
                    d.uncovered.add(t.mob);
                }
            }
            d.overhead = overhead;
            d.reason = d.uncovered.isEmpty() ? "attack" : "same-tick styles collide: covering the larger hit";
            return d;
        }
        if (!scans.isEmpty()) {
            d.overhead = scanOverhead(state, scans);
            d.reason = "blob scan";
            return d;
        }
        return d;
    }

    /** If another monster is due on the blob's attack tick, show the overhead that makes the blob copy its style. */
    private Style scanOverhead(GameState state, List<Threats.Threat> scans) {
        Set<SimMob> blobs = new HashSet<>();
        scans.forEach(t -> blobs.add(t.mob));
        Style wanted = null;
        int wantedHit = 0;
        Style fallback = null;
        int fallbackHit = 0;
        for (SimMob mob : Threats.hostileMobs(state)) {
            if (blobs.contains(mob)) {
                continue;
            }
            Style threat = mob.type.style;
            if (threat != null && threat != Style.MELEE && mob.maxHit > fallbackHit) {
                fallback = threat;
                fallbackHit = mob.maxHit;
            }
            int eta = threats.ticksUntilAttack(state, mob);
            if (eta < 0 || mob.speed <= 0) {
                continue;
            }
            if (threat != null && threat != Style.MELEE && (BLOB_ATTACK_IN - eta) % mob.speed == 0 && eta <= BLOB_ATTACK_IN) {
                if (mob.maxHit >= wantedHit) {
                    wanted = threat;
                    wantedHit = mob.maxHit;
                }
            }
        }
        if (wanted != null) {
            return wanted.opposite();
        }
        // Nothing known for that tick: make the blob copy the most dangerous magic / ranged monster alive.
        return fallback != null ? fallback.opposite() : DEFAULT_SCAN_OVERHEAD;
    }

    /** Cost of an option = what gets through now + the smaller of the two hits that clash on the blob's attack tick. */
    private Style scanAheadOverhead(GameState state, Map<Style, Double> value, List<Threats.Threat> scans, Style greedy) {
        Set<SimMob> blobs = new HashSet<>();
        scans.forEach(t -> blobs.add(t.mob));
        Map<Style, Integer> later = new EnumMap<>(Style.class);
        later.put(Style.MAGIC, 0);
        later.put(Style.RANGE, 0);
        for (SimMob mob : Threats.hostileMobs(state)) {
            Style style = mob.type.style;
            int eta = threats.ticksUntilAttack(state, mob);
            if (blobs.contains(mob) || style == null || style == Style.MELEE || eta < 0 || mob.speed <= 0) {
                continue;
            }
            if (eta <= BLOB_ATTACK_IN && (BLOB_ATTACK_IN - eta) % mob.speed == 0) {
                later.merge(style, mob.maxHit, Math::max);
            }
        }
        int blobHit = 0;
        for (Threats.Threat t : scans) {
            blobHit = Math.max(blobHit, t.maxHit);
        }
        double total = value.get(Style.MAGIC) + value.get(Style.RANGE) + value.get(Style.MELEE);
        // Protect from Melee leaves the blob's style to chance: only for a melee attack that is certain.
        boolean meleeAllowed = certainMelee(state);
        Style best = greedy == Style.MELEE && !meleeAllowed ? Style.MAGIC : greedy;
        double bestCost = scanCost(best, total, value, later, blobHit);
        for (Style s : Style.values()) {
            if (s == Style.MELEE && !meleeAllowed) {
                continue;
            }
            double c = scanCost(s, total, value, later, blobHit);
            if (c < bestCost - 0.01) {
                best = s;
                bestCost = c;
            }
        }
        return best;
    }

    private boolean certainMelee(GameState state) {
        for (Threats.Threat t : lastThreats) {
            if (t.kind == Threats.Kind.ATTACK && t.weight >= 1 && t.styles.size() == 1 && t.styles.get(0) == Style.MELEE) {
                return true;
            }
        }
        return false;
    }

    private static double scanCost(Style shown, double total, Map<Style, Double> value, Map<Style, Integer> later, int blobHit) {
        double now = total - value.get(shown);
        if (shown == Style.MELEE) {
            return now + blobHit / 2.0; // nothing usable scanned: the blob's style is a coin flip
        }
        int clash = later.get(shown); // the blob uses the other style, so a monster of the shown style clashes
        return now + (clash > 0 ? Math.min(clash, blobHit) : 0);
    }
}
