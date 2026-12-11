package com.bob.plugins.Inferno.solver;

/**
 * A tile in solver coordinates (x 11-39, y 14-43 walkable, y grows SOUTH,
 * Zuk at the north = low y). {@code ArenaGrid} converts to and from world coordinates.
 *
 * Immutable value: two tiles with the same x and y are equal, so tiles can be compared with
 * equals() and used as map keys.
 */
public final class Tile {
    private final int x;
    private final int y;

    public Tile(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int chebyshev(Tile other) {
        return Math.max(Math.abs(x - other.x), Math.abs(y - other.y));
    }

    public Tile plus(int dx, int dy) {
        return new Tile(x + dx, y + dy);
    }

    public int key() {
        return x * 64 + y;
    }

    public static Tile ofKey(int key) {
        return new Tile(key / 64, key % 64);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Tile)) {
            return false;
        }
        Tile other = (Tile) o;
        return x == other.x && y == other.y;
    }

    @Override
    public int hashCode() {
        return 31 * x + y;
    }

    @Override
    public String toString() {
        return "Tile[x=" + x + ", y=" + y + "]";
    }
}
