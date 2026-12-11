package com.bob.plugins.Inferno.platform;

import dev.reverie.api.Client;
import dev.reverie.api.input.Keyboard;
import dev.reverie.api.input.Mouse;
import dev.reverie.api.methods.widget.WidgetActions;
import net.runelite.api.widgets.Widget;

import java.awt.event.KeyEvent;

/**
 * Real input for a script that otherwise sends none.
 *
 * The fight is sent as direct menu actions (no mouse), so the game sees no mouse or keyboard input at
 * all. Left like that:
 *
 *  - after 5 minutes the client's idle timer logs the account out as soon as it is out of combat;
 *  - after a re-login, and again 20 minutes after the last real input, ranged attacks stop being
 *    carried out: the Attack command is sent, nothing fires, spells still work. It lasts until the
 *    next real input.
 *
 * So, while in the Inferno, this makes one real, harmless input every {@link #INTERVAL_MILLIS},
 * straight after a re-login, and whenever an attack in reach is not firing; it also winds the client's
 * idle timer back. The input is a click on the compass ("Look North") where one is found, otherwise a
 * mouse move and a Shift tap. It goes through Reverie's mouse (about 120-250 ms), after the tick's
 * actions have been sent.
 */
public final class KeepAlive {
    private static final Log log = Log.get(KeepAlive.class);
    /** Well inside the 5-minute logout and the 20-minute combat cut-off. */
    private static final long INTERVAL_MILLIS = 90_000;
    /** At most one click this often when attacks are starved, so a real problem elsewhere cannot make it click every tick. */
    private static final long URGENT_GAP_MILLIS = 9_000;
    /** A tick whose actions took longer than this has no room for a 250 ms click; wait for the next one. */
    private static final long BUSY_DISPATCH_MILLIS = 300;
    /** Client ticks (20 ms) of idleness at which the idle timer is wound back even if no click could be made: 3 minutes. */
    private static final int IDLE_BACKSTOP = 9_000;
    /** Client ticks of idleness under which real input counts as recent (30 s): no click is made on top of it. */
    private static final int RECENT_INPUT = 1_500;
    /** Top-level interfaces that hold the minimap: fixed, resizable classic, resizable modern. */
    private static final int[] TOP_LEVEL_GROUPS = {548, 161, 164};
    private static final String COMPASS_ACTION = "Look North";

    private long lastInputMillis = System.currentTimeMillis();
    private String urgent;
    private Integer compass;
    private boolean warnedNoCompass;

    /** Real clicks were just made (banking, entering): start the interval from now. */
    public void reset() {
        lastInputMillis = System.currentTimeMillis();
        urgent = null;
    }

    /** Ask for a click on the next tick that has room for it. */
    public void request(String reason) {
        if (urgent == null) {
            urgent = reason;
        }
    }

    private Widget findCompass() {
        if (compass != null) {
            Widget w = WidgetActions.get(compass);
            if (w != null && !w.isHidden() && hasAction(w)) {
                return w;
            }
            compass = null;
        }
        for (int group : TOP_LEVEL_GROUPS) {
            for (int child = 0; child < 120; child++) {
                Widget w = WidgetActions.get(group, child);
                if (w != null && !w.isHidden() && hasAction(w)) {
                    compass = w.getId();
                    return w;
                }
            }
        }
        return null;
    }

    private static boolean hasAction(Widget w) {
        String[] actions = w.getActions();
        if (actions == null) {
            return false;
        }
        for (String a : actions) {
            if (a != null && a.replaceAll("<[^>]*>", "").trim().equalsIgnoreCase(COMPASS_ACTION)) {
                return true;
            }
        }
        return false;
    }

    /** One real input. Returns what was done, for the log. */
    private String input() {
        try {
            Widget w = Client.getOnGameThread(this::findCompass);
            if (w != null && WidgetActions.interact(w, COMPASS_ACTION)) {
                return "compass click";
            }
        } catch (RuntimeException e) {
            log.warn("Keep-alive compass click failed: {}", e.toString());
        }
        if (!warnedNoCompass) {
            warnedNoCompass = true;
            log.warn("No compass ('{}') found to click; keeping the session alive with a mouse move and a Shift tap instead, which may not be enough to keep attacks going",
                    COMPASS_ACTION);
        }
        Mouse.move();
        Keyboard.typeKey(KeyEvent.VK_SHIFT);
        return "mouse move + Shift";
    }

    /**
     * Call once per fight tick, after the tick's actions have been sent.
     *
     * @param dispatchMillis how long this tick's actions took
     */
    public void afterTick(int tick, long dispatchMillis) {
        long now = System.currentTimeMillis();
        int idle = -1;
        try {
            idle = Client.getIdleTime();
        } catch (RuntimeException ignored) {
            // not readable right now
        }
        if (urgent == null && idle >= 0 && idle < RECENT_INPUT) {
            lastInputMillis = now; // someone (the user, or a script click) has just given real input
            return;
        }
        boolean due = now - lastInputMillis >= INTERVAL_MILLIS;
        boolean urgentDue = urgent != null && now - lastInputMillis >= URGENT_GAP_MILLIS;
        if ((due || urgentDue) && dispatchMillis <= BUSY_DISPATCH_MILLIS) {
            String reason = urgentDue ? urgent : "interval";
            long started = System.nanoTime();
            String how = input();
            Client.setIdleTime(0);
            lastInputMillis = System.currentTimeMillis();
            urgent = null;
            log.info("[inferno-keepalive] t={} {} ({}), idle was {} client ticks, took {} ms", tick, how, reason, idle,
                    (System.nanoTime() - started) / 1_000_000);
            return;
        }
        if (idle >= IDLE_BACKSTOP) {
            // Should not happen with a click every 90 s; stops the 5-minute logout if it ever does.
            Client.setIdleTime(0);
            log.warn("[inferno-keepalive] t={} idle timer had reached {} client ticks with no click made; wound it back", tick, idle);
        }
    }
}
