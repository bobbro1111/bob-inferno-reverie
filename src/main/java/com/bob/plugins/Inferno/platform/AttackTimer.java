package com.bob.plugins.Inferno.platform;

import com.bob.plugins.Inferno.state.GearSets;
import dev.reverie.api.methods.container.impl.equipment.Equipment;
import dev.reverie.api.methods.container.impl.equipment.EquipmentSlot;

import java.util.HashSet;
import java.util.Set;

/**
 * Our own attack cooldown. Reverie does not expose one, so it is rebuilt from our attack animations
 * and the weapon's speed.
 *
 * The value is the ticks until the next attack can happen, 1 meaning "the coming tick".
 *
 * It cannot stick above zero: it is "last attack tick + weapon speed - current tick", so it falls by one
 * every tick and is at most the weapon speed. A missed animation only makes it read "ready" early.
 */
public final class AttackTimer {
    private static final Log log = Log.get(AttackTimer.class);

    /**
     * Ancient spell casts: 10091 (single target) and 10092 (burst / barrage); 1978 / 1979 are the older
     * ids. Without them the cooldown reads "ready" after every cast.
     */
    private static final int[] CASTS = {10091, 10092, 1978, 1979};
    private static final int SPELL_SPEED = 5;

    /** Bows 426, crossbows 7552 (4230 older), Zaryte crossbow 9168, blowpipe 5061 (blazing 10656). */
    private static final int[] RANGED_ATTACKS = {426, 7552, 4230, 9168, 5061, 10656};
    /**
     * Seen on us but not attacks: drinking 829, death 836, and the block animations 424 / 1156 / 4177 /
     * 388 / 415 / 430.
     *
     * 430 (HUMAN_SPEAR_BLOCK in the client's table) and 415 (HUMAN_STAFF_BLOCK) are here and not in
     * RANGED_ATTACKS on purpose. 430 is what we play when we are hit with the blowpipe in hand; the
     * blowpipe's own shots are 5061. Counted as an attack, 430 would restart the cooldown every time we
     * are hit while holding the blowpipe.
     */
    private static final int[] NOT_ATTACKS = {829, 424, 1156, 4177, 388, 836, 415, 430};

    private final Set<Integer> reported = new HashSet<>();
    private int lastAttackTick = -100000;
    private int speed = 5;
    private int prevAnimation = -1;

    public void reset() {
        lastAttackTick = -100000;
        prevAnimation = -1;
    }

    private static boolean contains(int[] ids, int id) {
        for (int i : ids) {
            if (i == id) {
                return true;
            }
        }
        return false;
    }

    public static boolean isAttack(int animation) {
        return contains(CASTS, animation) || contains(RANGED_ATTACKS, animation);
    }

    private static int weaponSpeed() {
        return GearSets.speedOf(Equipment.getIdForSlot(EquipmentSlot.WEAPON));
    }

    /** Our animation changed to {@code animation} during {@code tick}. */
    public void onAnimation(int animation, int tick) {
        if (animation < 0) {
            return;
        }
        if (!isAttack(animation)) {
            if (!contains(NOT_ATTACKS, animation) && reported.add(animation)) {
                log.info("[inferno-id] tick {}: our own animation id={} (weapon {}) is not in the attack timer's tables; if it is an attack, add it to AttackTimer",
                        tick, animation, Equipment.getIdForSlot(EquipmentSlot.WEAPON));
            }
            return;
        }
        if (tick - lastAttackTick < 2) {
            return; // the same attack reported twice
        }
        lastAttackTick = tick;
        speed = contains(CASTS, animation) ? SPELL_SPEED : weaponSpeed();
    }

    /**
     * Backup for an attack whose event never came (the same animation id restarting may not count as a
     * change): an attack animation showing, with the cooldown run out, while we are on a target.
     */
    public void poll(int animation, boolean engaged, int tick) {
        boolean fresh = isAttack(animation) && (!isAttack(prevAnimation) || tick - lastAttackTick >= speed);
        if (fresh && engaged && tick - lastAttackTick >= speed) {
            lastAttackTick = tick;
            speed = contains(CASTS, animation) ? SPELL_SPEED : weaponSpeed();
        }
        prevAnimation = animation;
    }

    /** Ticks until we can attack again as seen at the snapshot of {@code tick}; 0 or less = ready. */
    public int cooldown(int tick) {
        return lastAttackTick + speed - tick;
    }
}
