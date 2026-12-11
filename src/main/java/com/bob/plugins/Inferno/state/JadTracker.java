package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Style;
import net.runelite.api.gameval.AnimationID;

import java.util.ArrayList;
import java.util.List;

/**
 * Queues every Jad attack that starts. The style is fixed by the animation; the overhead is read three
 * ticks after the animation starts, so each attack gets a
 * check tick of start + 3. An attack that has started still resolves if that Jad dies.
 */
public final class JadTracker {

    /** Jad reads the overhead this many ticks after its attack starts. */
    public static final int PRAYER_DELAY = 3;

    private final List<GameState.JadAttack> pending = new ArrayList<>();

    public void reset() {
        pending.clear();
    }

    private static Style styleOf(int animation) {
        if (animation == AnimationID.JALTOKJAD_ATTACK_MAGIC) {
            return Style.MAGIC;
        }
        if (animation == AnimationID.JALTOKJAD_ATTACK_RANGED) {
            return Style.RANGE;
        }
        return null;
    }

    public void onAnimation(int npcId, int npcIndex, int animation, int tick) {
        if (InfernoNpc.of(npcId) != InfernoNpc.JAD) {
            return;
        }
        Style style = styleOf(animation);
        if (style == null) {
            return;
        }
        for (GameState.JadAttack p : pending) {
            if (p.jadIndex() == npcIndex && tick - p.startTick() < 3) {
                return; // the same attack, seen again by polling
            }
        }
        pending.add(new GameState.JadAttack(npcIndex, style, tick, tick + PRAYER_DELAY));
    }

    /** Attacks whose check tick is still ahead of (or is) the tick about to be played. */
    public List<GameState.JadAttack> pending(int tick) {
        pending.removeIf(p -> p.checkTick() <= tick);
        return List.copyOf(pending);
    }
}
