package com.bob.plugins.Inferno.solver;

import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.state.GameState;
import dev.reverie.api.Unobfuscated;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Line of sight, mob movement and the forward projection, on the solver grid with the pillars as the only obstacles. */
public final class Los {

    public static final int MIN_X = 11;
    public static final int MAX_X = 39;
    public static final int MIN_Y = 14;
    public static final int MAX_Y = 43;

    /** A frozen mager keeps attacking. */
    public static final boolean FROZEN_MAGER_ATTACKS = true;

    private GameState state;
    private final Map<Long, Boolean> losCache = new HashMap<>();

    public void reset(GameState state) {
        this.state = state;
        losCache.clear();
    }

    public static boolean inArena(Tile t) {
        return t.x() >= MIN_X && t.x() <= MAX_X && t.y() >= MIN_Y && t.y() <= MAX_Y;
    }

    /** A tile the player can stand on (players are blocked by pillars only, never by mobs). */
    public boolean isWalkable(Tile t) {
        return inArena(t) && !state.solid(t.x(), t.y());
    }

    private boolean solid(int x, int y) {
        return state.solid(x, y);
    }

    /** Collision.collisionMath: do two squares (south-west anchored, y growing south) overlap? */
    public static boolean collides(int x, int y, int s, int x2, int y2, int s2) {
        return !(x > x2 + s2 - 1 || x + s - 1 < x2 || y - s + 1 > y2 || y < y2 - s2 + 1);
    }

    /** LineOfSight.hasLineOfSight from osrs-sdk. (x1, y1) is the viewer's south-west tile. */
    public boolean hasLineOfSight(int x1, int y1, int x2, int y2, int s, int r, boolean isNpc) {
        int dx = x2 - x1;
        int dy = y2 - y1;
        if (state.blocksSight(x1, y1) || state.blocksSight(x2, y2) || collides(x1, y1, s, x2, y2, 1)) {
            return false;
        }
        if (r == 1) {
            // Melee: orthogonally adjacent to the footprint, no diagonals.
            return (dx < s && dx >= 0 && (dy == 1 || dy == -s)) || (dy > -s && dy <= 0 && (dx == -1 || dx == s));
        }
        if (isNpc) {
            int tx = Math.max(x1, Math.min(x1 + s - 1, x2));
            int ty = Math.max(y1 - s + 1, Math.min(y1, y2));
            return hasLineOfSight(x2, y2, tx, ty, 1, r, false);
        }
        int dxAbs = Math.abs(dx);
        int dyAbs = Math.abs(dy);
        if (dxAbs > r || dyAbs > r) {
            return false;
        }
        if (dxAbs > dyAbs) {
            int xTile = x1;
            int y = (y1 << 16) + 0x8000;
            int slope = (dy << 16) / dxAbs;
            int xInc = dx > 0 ? 1 : -1;
            if (dy < 0) {
                y -= 1;
            }
            while (xTile != x2) {
                xTile += xInc;
                int yTile = y >>> 16;
                if (state.blocksSight(xTile, yTile)) {
                    return false;
                }
                y += slope;
                int newYTile = y >>> 16;
                if (newYTile != yTile && state.blocksSight(xTile, newYTile)) {
                    return false;
                }
            }
        } else if (dyAbs > 0) {
            int yTile = y1;
            int x = (x1 << 16) + 0x8000;
            int slope = (dx << 16) / dyAbs;
            int yInc = dy > 0 ? 1 : -1;
            if (dx < 0) {
                x -= 1;
            }
            while (yTile != y2) {
                yTile += yInc;
                int xTile = x >>> 16;
                if (state.blocksSight(xTile, yTile)) {
                    return false;
                }
                x += slope;
                int newXTile = x >>> 16;
                if (newXTile != xTile && state.blocksSight(newXTile, yTile)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean sees(int ax, int ay, int size, int range, Tile tile) {
        long key = ((((((long) ax * 64 + ay) * 64 + tile.x()) * 64 + tile.y()) * 8 + size) * 64) + range;
        Boolean value = losCache.get(key);
        if (value == null) {
            value = hasLineOfSight(ax, ay, tile.x(), tile.y(), size, range, true);
            losCache.put(key, value);
        }
        return value;
    }

    /** Would a mob of this size and range, south-west tile at {@code at}, see (and reach) a player on {@code tile}? */
    public boolean mobSeesTile(int size, int range, Tile at, Tile tile) {
        return sees(at.x(), at.y(), size, range, tile);
    }

    public boolean mobSeesTile(SimMob mob, Tile at, Tile tile) {
        return sees(at.x(), at.y(), mob.size, mob.range, tile);
    }

    /** Can a player on {@code tile} attack a mob of {@code size} at {@code mobAt} with {@code range} without being dragged? */
    public boolean playerSeesMob(Tile tile, int size, Tile mobAt, int range) {
        int bx = mobAt.x();
        int by = mobAt.y();
        double best = Double.MAX_VALUE;
        for (int xx = 0; xx < size; xx++) {
            for (int yy = 0; yy < size; yy++) {
                int px = mobAt.x() + xx;
                int py = mobAt.y() - yy;
                double d = Math.hypot(px - tile.x(), py - tile.y());
                if (d < best) {
                    best = d;
                    bx = px;
                    by = py;
                }
            }
        }
        return hasLineOfSight(tile.x(), tile.y(), bx, by, 1, range, false);
    }

    public boolean playerSeesMob(Tile tile, SimMob mob, Tile mobAt, int range) {
        return playerSeesMob(tile, mob.size, mobAt, range);
    }

    public static boolean isUnder(int size, Tile mobAt, Tile tile) {
        return collides(mobAt.x(), mobAt.y(), size, tile.x(), tile.y(), 1);
    }

    /** Inside the 1-tile ring around the footprint (diagonals included), not under it. */
    public static boolean inMeleeRing(int size, Tile mobAt, Tile tile) {
        return tile.x() >= mobAt.x() - 1
                && tile.x() <= mobAt.x() + size
                && tile.y() <= mobAt.y() + 1
                && tile.y() >= mobAt.y() - size
                && !isUnder(size, mobAt, tile);
    }

    /** Chebyshev gap between a tile and a footprint (0 = under it, 1 = melee ring). */
    public static int gap(Tile tile, int size, Tile mobAt) {
        int dx = Math.max(Math.max(mobAt.x() - tile.x(), 0), tile.x() - (mobAt.x() + size - 1));
        int dy = Math.max(Math.max(mobAt.y() - size + 1 - tile.y(), 0), tile.y() - mobAt.y());
        return Math.max(dx, dy);
    }

    public static int gap(Tile tile, SimMob mob) {
        return gap(tile, mob.size, mob.at());
    }

    private static List<Tile> xMovementTiles(Tile at, int size, int xOff, int yOff) {
        int start = yOff == -1 ? -1 : 0;
        int end = yOff == 1 ? size + 1 : size;
        List<Tile> tiles = new ArrayList<>();
        if (xOff == -1) {
            for (int i = start; i < end; i++) {
                tiles.add(new Tile(at.x() - 1, at.y() - i));
            }
        } else if (xOff == 1) {
            for (int i = start; i < end; i++) {
                tiles.add(new Tile(at.x() + size, at.y() - i));
            }
        }
        return tiles;
    }

    private static List<Tile> yMovementTiles(Tile at, int size, int xOff, int yOff) {
        int start = xOff == -1 ? -1 : 0;
        int end = xOff == 1 ? size + 1 : size;
        List<Tile> tiles = new ArrayList<>();
        if (yOff == -1) {
            for (int i = start; i < end; i++) {
                tiles.add(new Tile(at.x() + i, at.y() + 1));
            }
        } else if (yOff == 1) {
            for (int i = start; i < end; i++) {
                tiles.add(new Tile(at.x() + i, at.y() - size));
            }
        }
        return tiles;
    }

    /** A square that blocks a mob's step: another mob or a corpse. */
    public static final class Obstacle {
        private final Tile at;
        private final int size;

        public Obstacle(Tile at, int size) {
            this.at = at;
            this.size = size;
        }

        public Tile at() {
            return at;
        }

        public int size() {
            return size;
        }
    }

    /**
     * Mob.getNextMovementStep: where the south-west tile ends up after one step toward {@code target}.
     * Returns {@code at} unchanged when the mob is boxed in, null when the player is under it (the
     * engine then shuffles it in a random direction).
     */
    public Tile step(Tile at, int size, Tile target, boolean consumesSpace, List<Obstacle> obstacles) {
        if (collides(at.x(), at.y(), size, target.x(), target.y(), 1)) {
            return null;
        }
        int dx = at.x() + Integer.signum(target.x() - at.x());
        int dy = at.y() + Integer.signum(target.y() - at.y());
        if (collides(dx, dy, size, target.x(), target.y(), 1)) {
            dy = at.y(); // the corner-safespot rule
        }
        int xOff = dx - at.x();
        int yOff = at.y() - dy;
        boolean xSpace = free(xMovementTiles(at, size, xOff, yOff), consumesSpace, obstacles);
        boolean ySpace = free(yMovementTiles(at, size, xOff, yOff), consumesSpace, obstacles);
        boolean both = xSpace && ySpace;
        if (!both) {
            xSpace = free(xMovementTiles(at, size, xOff, 0), consumesSpace, obstacles);
            if (!xSpace) {
                ySpace = free(yMovementTiles(at, size, 0, yOff), consumesSpace, obstacles);
            }
        }
        if (both) {
            return new Tile(dx, dy);
        }
        if (xSpace) {
            return new Tile(dx, at.y());
        }
        if (ySpace) {
            return new Tile(at.x(), dy);
        }
        return at;
    }

    private boolean free(List<Tile> tiles, boolean consumesSpace, List<Obstacle> obstacles) {
        for (Tile t : tiles) {
            if (solid(t.x(), t.y())) {
                return false;
            }
            if (consumesSpace) {
                for (Obstacle o : obstacles) {
                    if (collides(t.x(), t.y(), 1, o.at().x(), o.at().y(), o.size())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** Every other space-consuming mob as an obstacle for {@code mob}, minus the ones in {@code ignore}. */
    public List<Obstacle> obstaclesFor(SimMob mob, Set<SimMob> ignore) {
        List<Obstacle> out = new ArrayList<>();
        for (SimMob other : state.mobs()) {
            if (other == mob || !other.type.consumesSpace() || (ignore != null && ignore.contains(other))) {
                continue;
            }
            if (other.type == InfernoNpc.PILLAR || other.type == InfernoNpc.PILLAR_DYING) {
                continue; // pillars are already solid tiles
            }
            out.add(new Obstacle(other.at(), other.size));
        }
        return out;
    }

    /** nextMobStep with the other mobs standing still. */
    public Tile nextMobStep(SimMob mob, Tile at, Tile target, Set<SimMob> ignore) {
        return step(at, mob.size, target, mob.type.consumesSpace(), obstaclesFor(mob, ignore));
    }

    public Tile nextMobStep(SimMob mob, Tile at, Tile target) {
        return nextMobStep(mob, at, target, null);
    }

    /**
     * Mobs that may be out of {@code mob}'s way by the time it moves this tick: earlier in the step
     * order and free to move themselves (or a meleer on the last tick of its dig).
     */
    public Set<SimMob> mobsThatMoveFirst(SimMob mob, Tile player) {
        Set<SimMob> out = new HashSet<>();
        for (SimMob other : state.mobs()) {
            if (other == mob || other.index >= mob.index || !other.alive()) {
                continue;
            }
            boolean thaws = other.frozen <= 0 || other.digTime == 1;
            Tile hunted = other.onPlayer ? player : other.aggroTile;
            if (thaws && other.stunned <= 0 && hunted != null && !mobSeesTile(other, other.at(), hunted)) {
                out.add(other);
            }
        }
        return out;
    }

    /** Walkable tiles within {@code radius} of any standing pillar, plus those within {@code nearPlayer} of {@code player}. */
    public List<Tile> candidateTiles(Tile player, int radius, int nearPlayer) {
        Map<Integer, Tile> seen = new LinkedHashMap<>();
        for (GameState.Pillar pillar : state.pillars()) {
            Tile p = pillar.at();
            for (int x = p.x() - radius; x < p.x() + pillar.size() + radius; x++) {
                for (int y = p.y() - pillar.size() + 1 - radius; y <= p.y() + radius; y++) {
                    add(seen, new Tile(x, y));
                }
            }
        }
        for (int x = player.x() - nearPlayer; x <= player.x() + nearPlayer; x++) {
            for (int y = player.y() - nearPlayer; y <= player.y() + nearPlayer; y++) {
                add(seen, new Tile(x, y));
            }
        }
        return new ArrayList<>(seen.values());
    }

    private void add(Map<Integer, Tile> seen, Tile t) {
        if (t.x() >= 0 && t.y() >= 0 && t.x() < 64 && t.y() < 64 && !seen.containsKey(t.key()) && isWalkable(t)) {
            seen.put(t.key(), t);
        }
    }

    public enum ProjStyle {
        @Unobfuscated
        MAGIC,
        @Unobfuscated
        RANGE,
        @Unobfuscated
        MELEE,
        @Unobfuscated
        BLOB
    }

    /** A mob as the projection steps it. {@code mob} is null for bloblets that have not spawned yet. */
    public static final class ProjMob {
        public SimMob mob;
        public InfernoNpc type;
        public ProjStyle style;
        public int maxHit;
        public int size;
        public int range;
        public int speed;
        public Tile at;
        public int delay;
        public int stunned;
        public int frozen;
        public int spawnIn;
        public boolean scan;
        public boolean mixesMelee;

        ProjMob copy() {
            ProjMob c = new ProjMob();
            c.mob = mob;
            c.type = type;
            c.style = style;
            c.maxHit = maxHit;
            c.size = size;
            c.range = range;
            c.speed = speed;
            c.at = at;
            c.delay = delay;
            c.stunned = stunned;
            c.frozen = frozen;
            c.spawnIn = spawnIn;
            c.scan = scan;
            c.mixesMelee = mixesMelee;
            return c;
        }
    }

    public static final class ProjAttack {
        private final int tick;
        private final int index;
        private final ProjStyle style;
        private final int maxHit;
        private final boolean coinFlip;

        public ProjAttack(int tick, int index, ProjStyle style, int maxHit, boolean coinFlip) {
            this.tick = tick;
            this.index = index;
            this.style = style;
            this.maxHit = maxHit;
            this.coinFlip = coinFlip;
        }

        public int tick() {
            return tick;
        }

        public int index() {
            return index;
        }

        public ProjStyle style() {
            return style;
        }

        public int maxHit() {
            return maxHit;
        }

        public boolean coinFlip() {
            return coinFlip;
        }
    }

    public static final class Corpse {
        private final Tile at;
        private final int size;
        private final int ttl;

        public Corpse(Tile at, int size, int ttl) {
            this.at = at;
            this.size = size;
            this.ttl = ttl;
        }

        public Tile at() {
            return at;
        }

        public int size() {
            return size;
        }

        public int ttl() {
            return ttl;
        }
    }

    public static final class Projection {
        public final List<ProjAttack> attacks = new ArrayList<>();
        public List<ProjMob> last = List.of();
        /** The player would be standing under a mob at some point. */
        public boolean under;
    }

    /**
     * Step every mob forward. {@code playerTiles.get(k)} is the player's tile at the end of tick k
     * (index 0 = now); the last entry is reused past the end of the path.
     */
    public Projection projectMobs(List<ProjMob> mobs, List<Tile> playerTiles, int ticks, List<Corpse> corpses) {
        List<ProjMob> sims = new ArrayList<>(mobs.size());
        for (ProjMob m : mobs) {
            sims.add(m.copy());
        }
        Projection out = new Projection();
        for (int tick = 1; tick <= ticks; tick++) {
            Tile target = playerTiles.get(Math.min(tick - 1, playerTiles.size() - 1));
            for (int index = 0; index < sims.size(); index++) {
                ProjMob s = sims.get(index);
                if (s.spawnIn > 0) {
                    s.spawnIn--;
                    if (s.spawnIn > 0) {
                        continue;
                    }
                }
                boolean before = sees(s.at.x(), s.at.y(), s.size, s.range, target);
                boolean underBefore = collides(s.at.x(), s.at.y(), s.size, target.x(), target.y(), 1);
                if (!before && !underBefore && s.frozen <= 0 && s.stunned <= 0 && s.delay <= s.speed) {
                    List<Obstacle> obstacles = new ArrayList<>();
                    for (Corpse c : corpses) {
                        if (c.ttl() >= tick) {
                            obstacles.add(new Obstacle(c.at(), c.size()));
                        }
                    }
                    for (ProjMob o : sims) {
                        if (o != s && o.spawnIn <= 0) {
                            obstacles.add(new Obstacle(o.at, o.size));
                        }
                    }
                    Tile next = step(s.at, s.size, target, true, obstacles);
                    if (next != null) {
                        s.at = next;
                    }
                }
                boolean after = sees(s.at.x(), s.at.y(), s.size, s.range, target);
                boolean underAfter = collides(s.at.x(), s.at.y(), s.size, target.x(), target.y(), 1);
                out.under = out.under || underAfter;
                s.delay--;
                boolean ring = s.mixesMelee
                        && target.x() >= s.at.x() - 1
                        && target.x() <= s.at.x() + s.size
                        && target.y() <= s.at.y() + 1
                        && target.y() >= s.at.y() - s.size;
                if (s.style == ProjStyle.BLOB) {
                    if (s.stunned <= 0) {
                        boolean rescans = after && !before;
                        if (s.scan && s.delay <= 0 && !rescans) {
                            out.attacks.add(new ProjAttack(tick, index, s.style, s.maxHit, ring));
                            s.scan = false;
                            s.delay = 3;
                        } else if (after && (!before || (!s.scan && s.delay <= 0))) {
                            s.scan = true;
                            s.delay = 3;
                        }
                    }
                } else {
                    boolean frozenBlocks = !FROZEN_MAGER_ATTACKS && s.type == InfernoNpc.MAGER && s.frozen > 0;
                    if (s.stunned <= 0 && !frozenBlocks && s.delay <= 0 && after && !underAfter) {
                        out.attacks.add(new ProjAttack(tick, index, s.style, s.maxHit, ring));
                        s.delay = s.speed;
                    }
                }
                s.stunned--;
                s.frozen--;
            }
        }
        out.last = sims;
        return out;
    }

    private static final int[][] PATH_DIRECTIONS = {
            {-1, 0}, {1, 0}, {0, 1}, {0, -1}, {-1, 1}, {1, 1}, {-1, -1}, {1, -1},
    };

    /**
     * Shortest-path tree from one tile: breadth-first in the game's direction order (W, E, S, N, then
     * the diagonals), so a route read from it is the route the client's walk click takes.
     */
    public final class PathTree {
        private final Map<Integer, Integer> parent = new HashMap<>();
        private final int start;

        public PathTree(Tile from) {
            start = from.key();
            parent.put(start, -1);
            List<Tile> queue = new ArrayList<>();
            queue.add(from);
            for (int head = 0; head < queue.size(); head++) {
                Tile node = queue.get(head);
                for (int i = 0; i < PATH_DIRECTIONS.length; i++) {
                    int x = node.x() + PATH_DIRECTIONS[i][0];
                    int y = node.y() + PATH_DIRECTIONS[i][1];
                    if (x < 0 || y < 0 || x >= 64 || y >= 64 || solid(x, y)) {
                        continue;
                    }
                    if (i >= 4 && (solid(node.x(), y) || solid(x, node.y()))) {
                        continue;
                    }
                    int key = x * 64 + y;
                    if (parent.containsKey(key)) {
                        continue;
                    }
                    parent.put(key, node.key());
                    queue.add(new Tile(x, y));
                }
            }
        }

        /** Tiles from the first step to {@code to} inclusive; null when unreachable. */
        public List<Tile> route(Tile to) {
            int at = to.key();
            if (!parent.containsKey(at)) {
                return null;
            }
            List<Tile> route = new ArrayList<>();
            while (at != start) {
                route.add(Tile.ofKey(at));
                at = parent.get(at);
            }
            Collections.reverse(route);
            return route;
        }
    }

    /** The tile the player ends each tick on while going to {@code to} (index 0 = start); null when unreachable. */
    public List<Tile> projectPlayerPath(PathTree tree, Tile from, Tile to, boolean running, int maxTicks) {
        List<Tile> tiles = new ArrayList<>();
        tiles.add(from);
        if (from.equals(to)) {
            return tiles;
        }
        List<Tile> route = tree.route(to);
        if (route == null) {
            return null;
        }
        int speed = running ? 2 : 1;
        if (route.size() > maxTicks * speed) {
            return null;
        }
        for (int tick = 1; (tick - 1) * speed < route.size(); tick++) {
            tiles.add(route.get(Math.min(tick * speed, route.size()) - 1));
        }
        return tiles;
    }
}
