package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.solver.Tile;
import com.bob.plugins.Inferno.platform.Coord;
import com.bob.plugins.Inferno.platform.Log;

import java.util.List;

/**
 * Converts between the solver grid (y grows south) and world template
 * coordinates. The Inferno is instanced, but template coordinates are the same in every instance, so
 * one calibration holds for good.
 *
 * Calibrated from the pillars (south-west tiles in the solver grid: north 28,21 / west 11,23 /
 * south 21,37), or on wave 69 from Zuk (22,8). The origin found is logged so it can be checked.
 */
public final class ArenaGrid {
    private static final Log log = Log.get(ArenaGrid.class);

    public static final Tile[] PILLARS = {new Tile(28, 21), new Tile(11, 23), new Tile(21, 37)};
    private static final Tile ZUK = new Tile(22, 8);

    private boolean calibrated;
    private int ox;
    private int oy;
    private int floor;

    public boolean calibrated() {
        return calibrated;
    }

    public Tile toSim(Coord template) {
        return new Tile(template.x() - ox, oy - template.y());
    }

    /** Template coordinate of a solver tile (World.directWalk converts it to the instance). */
    public Coord toWorld(Tile tile) {
        return new Coord(ox + tile.x(), oy - tile.y(), floor);
    }

    private void set(int ox, int oy, int floor, String how) {
        if (!calibrated || this.ox != ox || this.oy != oy) {
            log.info("Inferno arena origin set from {}: ox={} oy={} floor={} (solver x = world x - ox, solver y = oy - world y)",
                    how, ox, oy, floor);
        }
        this.ox = ox;
        this.oy = oy;
        this.floor = floor;
        calibrated = true;
    }

    private static boolean inArena(int x, int y) {
        return x >= 10 && x <= 40 && y >= 9 && y <= 44;
    }

    /**
     * Try every pairing of an observed pillar with a known pillar position and keep the origin under
     * which all observed pillars sit on known positions and the player is inside the arena.
     */
    public boolean calibrateFromPillars(List<Coord> pillarSouthWests, Coord player) {
        if (pillarSouthWests.isEmpty()) {
            return calibrated;
        }
        int bestScore = -1;
        int bestOx = 0;
        int bestOy = 0;
        boolean ambiguous = false;
        for (Coord observed : pillarSouthWests) {
            for (Tile known : PILLARS) {
                int cox = observed.x() - known.x();
                int coy = observed.y() + known.y();
                int matched = 0;
                for (Coord p : pillarSouthWests) {
                    for (Tile k : PILLARS) {
                        if (p.x() - cox == k.x() && coy - p.y() == k.y()) {
                            matched++;
                        }
                    }
                }
                if (matched != pillarSouthWests.size()) {
                    continue;
                }
                int score = matched * 2 + (inArena(player.x() - cox, coy - player.y()) ? 1 : 0);
                if (score > bestScore) {
                    bestScore = score;
                    bestOx = cox;
                    bestOy = coy;
                    ambiguous = false;
                } else if (score == bestScore && (cox != bestOx || coy != bestOy)) {
                    ambiguous = true;
                }
            }
        }
        if (bestScore < 0) {
            log.warn("Inferno pillars at {} do not match the known layout; arena not calibrated", pillarSouthWests);
            return calibrated;
        }
        if (ambiguous && calibrated) {
            return true; // keep what an unambiguous earlier pass found
        }
        if (ambiguous) {
            log.warn("Inferno arena calibration is ambiguous with {} pillar(s) left; using the first fit", pillarSouthWests.size());
        }
        set(bestOx, bestOy, player.floor(), pillarSouthWests.size() + " pillar(s)");
        return true;
    }

    /** Wave 69 without an earlier calibration: Zuk's south-west tile is (22, 8) in the solver grid. */
    public void calibrateFromZuk(Coord zukSouthWest) {
        if (!calibrated) {
            set(zukSouthWest.x() - ZUK.x(), zukSouthWest.y() + ZUK.y(), zukSouthWest.floor(), "Zuk");
        }
    }
}
