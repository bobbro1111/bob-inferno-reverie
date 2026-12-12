package com.bob.plugins.Inferno.data;

import dev.reverie.api.Unobfuscated;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.NpcID;

/** Every NPC of the Inferno with the numbers the solver plans around. */
public enum InfernoNpc {
    @Unobfuscated
    NIBBLER("Nibbler", ids(NpcID.INFERNO_NIBBLER), 1, 10, 4, Style.MELEE, 4, 1, anims(AnimationID.JALNIB_ATTACK)),
    @Unobfuscated
    BAT("Bat", ids(NpcID.INFERNO_CREATURE_HARPIE), 2, 25, 19, Style.RANGE, 3, 4, anims(AnimationID.JALMEJRAH_ATTACK)),
    @Unobfuscated
    BLOB("Blob", ids(NpcID.INFERNO_CREATURE_SPLITTER), 3, 40, 29, null, 6, 15,
            anims(AnimationID.JALAK_ATTACK_MAGIC, AnimationID.JALAK_ATTACK_RANGED, AnimationID.JALAK_ATTACK_MELEE)),
    @Unobfuscated
    BLOBLET_RANGE("Bloblet (range)", ids(NpcID.INFERNO_CREATURE_SPLITTER_RANGE), 1, 15, 18, Style.RANGE, 4, 15,
            anims(AnimationID.JALAK_ATTACK_RANGED, AnimationID.JALAK_ATTACK_MAGIC, AnimationID.JALAK_ATTACK_MELEE)),
    @Unobfuscated
    BLOBLET_MAGE("Bloblet (mage)", ids(NpcID.INFERNO_CREATURE_SPLITTER_MAGE), 1, 15, 18, Style.MAGIC, 4, 15,
            anims(AnimationID.JALAK_ATTACK_MAGIC, AnimationID.JALAK_ATTACK_RANGED, AnimationID.JALAK_ATTACK_MELEE)),
    @Unobfuscated
    BLOBLET_MELEE("Bloblet (melee)", ids(NpcID.INFERNO_CREATURE_SPLITTER_MELEE), 1, 15, 18, Style.MELEE, 4, 1,
            anims(AnimationID.JALAK_ATTACK_MELEE, AnimationID.JALAK_ATTACK_MAGIC, AnimationID.JALAK_ATTACK_RANGED)),
    @Unobfuscated
    MELEER("Meleer", ids(NpcID.INFERNO_CREATURE_MELEE), 4, 75, 49, Style.MELEE, 4, 1, anims(AnimationID.JALIMKOT_ATTACK)),
    @Unobfuscated
    RANGER("Ranger", ids(NpcID.INFERNO_CREATURE_RANGER, NpcID.INFERNO_RANGER_FINALWAVE), 3, 125, 46, Style.RANGE, 4, 15,
            anims(AnimationID.JALXIL_ATTACK_RANGED, AnimationID.JALXIL_ATTACK_MELEE)),
    // The cache calls the mager's animations JALAKXIL_* (it is the one with a RESURRECT animation).
    @Unobfuscated
    MAGER("Mager", ids(NpcID.INFERNO_CREATURE_MAGER, NpcID.INFERNO_MAGER_FINALWAVE), 4, 220, 70, Style.MAGIC, 4, 15,
            anims(AnimationID.JALAKXIL_ATTACK_MAGIC, AnimationID.JALAKXIL_ATTACK_MELEE)),
    @Unobfuscated
    JAD("Jad", ids(NpcID.INFERNO_JAD, NpcID.INFERNO_JAD_FINALWAVE), 5, 350, 113, null, 8, 50,
            anims(AnimationID.JALTOKJAD_ATTACK_MAGIC, AnimationID.JALTOKJAD_ATTACK_RANGED, AnimationID.JALTOKJAD_ATTACK_MELEE)),
    @Unobfuscated
    JAD_HEALER("Jad healer", ids(NpcID.INFERNO_JAD_HEALER, NpcID.INFERNO_JAD_HEALER_FINALWAVE), 1, 90, 18, Style.MELEE, 4, 1,
            anims(2637)),
    @Unobfuscated
    ZUK("TzKal-Zuk", ids(NpcID.INFERNO_TZKALZUK_PLACEHOLDER), 7, 1200, 251, null, 10, 50, anims(AnimationID.ZUK_ATTACK)),
    @Unobfuscated
    SHIELD("Ancestral Glyph", ids(NpcID.INFERNO_MOVING_SAFESPOT), 5, 600, 0, null, 0, 0, anims()),
    @Unobfuscated
    ZUK_HEALER("Zuk healer", ids(NpcID.INFERNO_ZUK_HEALER), 1, 75, 10, null, 3, 50, anims(2868)),
    @Unobfuscated
    PILLAR("Pillar", ids(NpcID.INFERNO_INVISIBLE_3X3), 3, 255, 0, null, 0, 0, anims()),
    @Unobfuscated
    PILLAR_DYING("Pillar (falling)", ids(NpcID.INFERNO_SAFESPOT_DYING), 3, 0, 0, null, 0, 0, anims());

    public final String label;
    public final int[] ids;
    public final int size;
    public final int maxHp;
    public final int maxHit;
    /** Fixed style; null for the blob (follows the scanned overhead) and for mobs scheduled separately. */
    public final Style style;
    public final int speed;
    public final int range;
    public final int[] attackAnimations;

    InfernoNpc(String label, int[] ids, int size, int maxHp, int maxHit, Style style, int speed, int range, int[] attackAnimations) {
        this.label = label;
        this.ids = ids;
        this.size = size;
        this.maxHp = maxHp;
        this.maxHit = maxHit;
        this.style = style;
        this.speed = speed;
        this.range = range;
        this.attackAnimations = attackAnimations;
    }

    private static int[] ids(int... ids) {
        return ids;
    }

    private static int[] anims(int... ids) {
        return ids;
    }

    public static InfernoNpc of(int npcId) {
        for (InfernoNpc type : values()) {
            for (int id : type.ids) {
                if (id == npcId) {
                    return type;
                }
            }
        }
        return null;
    }

    public boolean attackAnimation(int animation) {
        for (int id : attackAnimations) {
            if (id == animation) {
                return true;
            }
        }
        return false;
    }

    /** Animation it plays when hit (it can hide an attack animation on the same tick); -1 if not known. */
    public int defendAnimation() {
        switch (this) {
            case BAT:
                return AnimationID.JALMEJRAH_DEFEND;
            case BLOB:
            case BLOBLET_RANGE:
            case BLOBLET_MAGE:
            case BLOBLET_MELEE:
                return AnimationID.JALAK_DEFEND;
            case MELEER:
                return AnimationID.JALIMKOT_DEFEND;
            case RANGER:
                return AnimationID.JALXIL_DEFEND;
            case NIBBLER:
                return AnimationID.JALNIB_DEFEND;
            default:
                return -1;
        }
    }

    /** Mobs the generic threat predictor handles (Jad, Zuk and the Zuk healers are scheduled separately). */
    public boolean handled() {
        switch (this) {
            case MAGER:
            case MELEER:
            case RANGER:
            case BLOB:
            case BAT:
            case BLOBLET_RANGE:
            case BLOBLET_MAGE:
            case BLOBLET_MELEE:
            case JAD_HEALER:
                return true;
            default:
                return false;
        }
    }

    /** 50% melee roll against a player inside the 1-tile ring around the footprint. */
    public boolean mixesMelee() {
        return this == MAGER || this == RANGER || this == BLOB;
    }

    /** A mager can bring these back. */
    public boolean revivable() {
        return this == MAGER || this == RANGER || this == MELEER || this == BLOB || this == BAT;
    }

    /** Nibblers never block movement. */
    public boolean consumesSpace() {
        return this != NIBBLER;
    }

    public boolean bloblet() {
        return this == BLOBLET_RANGE || this == BLOBLET_MAGE || this == BLOBLET_MELEE;
    }

    /** Ticks a corpse keeps blocking movement after the killing blow. */
    public int deathTicks() {
        switch (this) {
            case RANGER:
                return 5;
            case MELEER:
                return 6;
            default:
                return 3;
        }
    }
}
