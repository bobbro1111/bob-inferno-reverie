package com.bob.plugins.Inferno.platform;

/** A world tile. Inside the Inferno the solver works in template space (the real map the instance was copied from). */
public final class Coord {
    private final int x;
    private final int y;
    private final int floor;

    public Coord(int x, int y, int floor) {
        this.x = x;
        this.y = y;
        this.floor = floor;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int floor() {
        return floor;
    }

    public int regionId() {
        return ((x >> 6) << 8) | (y >> 6);
    }

    public int distanceTo(Coord other) {
        return Math.max(Math.abs(x - other.x), Math.abs(y - other.y));
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Coord)) {
            return false;
        }
        Coord c = (Coord) o;
        return c.x == x && c.y == y && c.floor == floor;
    }

    @Override
    public int hashCode() {
        return (x * 31 + y) * 31 + floor;
    }

    @Override
    public String toString() {
        return "(" + x + ", " + y + ", " + floor + ")";
    }
}
