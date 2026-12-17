package com.bob.plugins.Inferno.platform;

import dev.reverie.api.Client;
import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.container.impl.equipment.Equipment;
import dev.reverie.api.methods.interactive.Players;
import dev.reverie.api.methods.map.Tile;
import dev.reverie.api.methods.prayer.Prayer;
import dev.reverie.api.methods.prayer.Prayers;
import dev.reverie.api.wrappers.graphics.SpotAnimation;
import dev.reverie.api.wrappers.interactive.Character;
import dev.reverie.api.wrappers.interactive.NPC;
import dev.reverie.api.wrappers.interactive.Player;
import dev.reverie.api.wrappers.map.Region;

import java.util.ArrayList;
import java.util.List;

/** Small readers over the Reverie API. */
public final class Rv {
    /** Client cycles (20 ms) per game tick. */
    public static final int CYCLES_PER_TICK = 30;

    private Rv() {
    }

    public static Coord coord(Tile t) {
        return t == null ? null : new Coord(t.getX(), t.getY(), t.getZ());
    }

    public static Tile tile(Coord c) {
        return new Tile(c.x(), c.y(), c.floor());
    }

    /** Instance tile -> the real map tile it was copied from (unchanged outside an instance). */
    public static Coord template(Tile instanceTile) {
        if (instanceTile == null) {
            return null;
        }
        Tile real = Region.fromInstance(instanceTile);
        return coord(real == null ? instanceTile : real);
    }

    /** Real map tile -> the copy of it in the loaded instance nearest the player (the tile itself outside an instance). */
    public static Tile instance(Coord template) {
        Tile real = tile(template);
        List<Tile> copies = Region.toInstance(real);
        if (copies == null || copies.isEmpty()) {
            return real;
        }
        Tile here = playerTile();
        Tile best = null;
        for (Tile t : copies) {
            if (best == null || (here != null && t.distance(here) < best.distance(here))) {
                best = t;
            }
        }
        return best;
    }

    public static Player local() {
        return Players.getLocal();
    }

    /** The tile the server has us on, in loaded-scene (instance) coordinates. */
    public static Tile playerTile() {
        Player p = Players.getLocal();
        if (p == null) {
            return null;
        }
        Tile t = p.getServerTile();
        return t != null ? t : p.getTile();
    }

    public static Coord playerWorld() {
        return coord(playerTile());
    }

    public static Coord playerTemplate() {
        return template(playerTile());
    }

    public static int tick() {
        return Client.getGameTick();
    }

    /** Health bar reading in percent, or -1 while no health bar is showing (Reverie's own getter reads 100 then). */
    public static int healthPercent(Character c) {
        int ratio = c.getHealthRatio();
        int scale = c.getHealthScale();
        if (ratio < 0 || scale <= 0) {
            return -1;
        }
        return (int) Math.ceil(ratio * 100.0 / scale);
    }

    /** South-west tile the server has the NPC on, in template space. */
    public static Coord npcTemplate(NPC npc) {
        Tile t = npc.getServerTile();
        return template(t != null ? t : npc.getTrueTile());
    }

    public static List<Integer> spotAnimations(Character c) {
        List<Integer> ids = new ArrayList<>();
        List<SpotAnimation> list = c.getSpotAnimations();
        if (list != null) {
            for (SpotAnimation s : list) {
                ids.add(s.getAnimationId());
            }
        }
        int single = c.getSpotAnimation();
        if (single > 0 && !ids.contains(single)) {
            ids.add(single);
        }
        return ids;
    }

    /** We are interacting with something (attacking, following). */
    public static boolean engaged() {
        Player p = Players.getLocal();
        return p != null && p.getInteractingIndex() >= 0;
    }

    public static boolean engagedWith(NPC npc) {
        Player p = Players.getLocal();
        return p != null && npc != null && p.getInteractingIndex() == npc.getIndex();
    }

    public static boolean moving() {
        Player p = Players.getLocal();
        return p != null && p.isMoving();
    }

    public static boolean has(int... ids) {
        return Inventory.contains(ids) || Equipment.contains(ids);
    }

    public static List<Prayer> activePrayers() {
        List<Prayer> out = new ArrayList<>();
        Prayer[] on = Prayers.getActive();
        if (on != null) {
            for (Prayer p : on) {
                out.add(p);
            }
        }
        return out;
    }

    public static Prayer overhead() {
        for (Prayer p : new Prayer[] {Prayer.PROTECT_FROM_MAGIC, Prayer.PROTECT_FROM_MISSILES, Prayer.PROTECT_FROM_MELEE}) {
            if (Prayers.isActive(p)) {
                return p;
            }
        }
        return null;
    }

    // "Move mouse when manipulating" is in the javadoc but not in every client build, so it is reached
    // by name and skipped where it does not exist.

    /** Null when this client build has no such setting. */
    public static Boolean mouseMoveWhenManipulating() {
        try {
            return (Boolean) Client.class.getMethod("isMouseMoveWhenManipulating").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Whether the player's own mouse reaches the game while a script runs; null when this client build cannot say. */
    public static Boolean handMouse() {
        try {
            return (Boolean) Class.forName("dev.reverie.api.input.Mouse").getMethod("isHandMouseEnabled").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** Lets the player's own mouse through to the game, or blocks it again. False when this client build has no such switch. */
    public static boolean setHandMouse(boolean enabled) {
        try {
            Class.forName("dev.reverie.api.input.Mouse").getMethod("enabledHandMouse", boolean.class).invoke(null, enabled);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return false;
        }
    }

    public static void setMouseMoveWhenManipulating(boolean move) {
        try {
            Client.class.getMethod("setMouseMoveWhenManipulating", boolean.class).invoke(null, move);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // not in this build
        }
    }
}
