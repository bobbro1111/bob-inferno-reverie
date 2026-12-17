package com.bob.plugins.Inferno;

import com.bob.plugins.Inferno.behaviors.InfernoBehavior;
import com.bob.plugins.Inferno.platform.Coord;
import com.bob.plugins.Inferno.platform.Rv;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import dev.reverie.api.methods.map.Tile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The status panel and the tile markers, drawn by hand in the script's onPaint (Reverie has no overlay
 * annotations).
 */
public final class InfernoOverlay {
    private static final Color TEXT = new Color(0xffcc33);
    private static final Color ACCENT = new Color(0xff5a1f);
    private static final Color BACKGROUND = new Color(0x2b, 0x14, 0x08, 0xf0);
    private static final Color BORDER = new Color(0x6b2a12);
    private static final Color WARNING = new Color(0xff6060);
    /** Goal tile of the solver: green. */
    private static final Color GOAL_FILL = new Color(0x40, 0xd0, 0x60, 0x55);
    private static final Color GOAL_LINE = new Color(0x40, 0xd0, 0x60, 0xdd);
    /** Zuk shield safe span: blue. */
    private static final Color SHIELD_FILL = new Color(0x3f, 0xc7, 0xff, 0x22);
    private static final Color SHIELD_LINE = new Color(0x3f, 0xc7, 0xff, 0xaa);
    /** Zuk healer spark blasts: red. */
    private static final Color SPARK_FILL = new Color(0xff, 0x30, 0x30, 0x55);
    private static final Color SPARK_LINE = new Color(0xff, 0x30, 0x30, 0xdd);

    private static final Font TITLE = new Font(Font.SANS_SERIF, Font.BOLD, 13);
    private static final Font BODY = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    private static final int X = 8;
    private static final int Y = 28;
    private static final int WIDTH = 300;
    private static final int LINE = 16;

    private final InfernoBehavior inferno;
    private final Supplier<String> runtime;

    public InfernoOverlay(InfernoBehavior inferno, Supplier<String> runtime) {
        this.inferno = inferno;
        this.runtime = runtime;
    }

    public void paint(Graphics2D g) {
        try {
            tiles(g, inferno.shieldSpan(), SHIELD_FILL, SHIELD_LINE);
            tiles(g, inferno.sparkTiles(), SPARK_FILL, SPARK_LINE);
            tiles(g, inferno.goalTiles(), GOAL_FILL, GOAL_LINE);
        } catch (RuntimeException ignored) {
            // a tile that left the scene mid-frame: skip the markers for this frame
        }
        panel(g);
    }

    /** Template tile -> instance tile, looked up once per game tick instead of once per frame. */
    private final Map<Coord, Tile> instanceTiles = new HashMap<>();
    private int cachedTick = -1;

    private Tile instance(Coord c) {
        int tick = Rv.tick();
        if (tick != cachedTick) {
            cachedTick = tick;
            instanceTiles.clear();
        }
        return instanceTiles.computeIfAbsent(c, Rv::instance);
    }

    private void tiles(Graphics2D g, List<Coord> coords, Color fill, Color line) {
        for (Coord c : coords) {
            Polygon p = instance(c).getPolygon();
            if (p == null || p.npoints == 0) {
                continue;
            }
            g.setColor(fill);
            g.fillPolygon(p);
            g.setColor(line);
            g.drawPolygon(p);
        }
    }

    private void panel(Graphics2D g) {
        String[][] rows = {
                {"Task", TaskTracker.get()},
                {"Wave", inferno.wave()},
                {"Overhead", inferno.overhead()},
                {"Next Zuk Set", inferno.setTimer()},
                {"Actions / tick", inferno.actions()},
                {"Runtime", runtime.get()},
        };
        g.setFont(BODY);
        List<String> warning = wrap(inferno.warning(), g.getFontMetrics(), WIDTH - 16);
        int height = 24 + (rows.length + warning.size()) * LINE + 6;
        g.setColor(BACKGROUND);
        g.fillRect(X, Y, WIDTH, height);
        g.setColor(BORDER);
        g.drawRect(X, Y, WIDTH, height);
        g.setFont(TITLE);
        g.setColor(ACCENT);
        g.drawString("Bob Inferno", X + 8, Y + 16);
        g.setFont(BODY);
        FontMetrics fm = g.getFontMetrics();
        int y = Y + 24 + LINE - 4;
        for (String[] row : rows) {
            g.setColor(ACCENT);
            g.drawString(row[0], X + 8, y);
            g.setColor(TEXT);
            String value = row[1] == null ? "-" : row[1];
            int max = WIDTH - 112;
            while (value.length() > 4 && fm.stringWidth(value) > max) {
                value = value.substring(0, value.length() - 2);
            }
            g.drawString(value, X + 104, y);
            y += LINE;
        }
        g.setColor(WARNING);
        for (String line : warning) {
            g.drawString(line, X + 8, y);
            y += LINE;
        }
    }

    /** {@code text} as "Warning: ..." broken into lines no wider than {@code width}; nothing for null. */
    private static List<String> wrap(String text, FontMetrics fm, int width) {
        List<String> lines = new ArrayList<>();
        if (text == null) {
            return lines;
        }
        String line = "";
        for (String word : ("Warning: " + text).split(" ")) {
            String longer = line.isEmpty() ? word : line + " " + word;
            if (!line.isEmpty() && fm.stringWidth(longer) > width) {
                lines.add(line);
                line = word;
            } else {
                line = longer;
            }
        }
        lines.add(line);
        return lines;
    }
}
