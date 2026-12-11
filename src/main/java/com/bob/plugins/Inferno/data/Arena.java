package com.bob.plugins.Inferno.data;

/** Fixed numbers of the Inferno: wave numbers, Zuk's thresholds and timers, and the rows of its lane (solver grid, y grows south). */
public final class Arena {

    public static final int WAVE_JAD = 67;
    public static final int WAVE_TRIPLE_JAD = 68;
    public static final int WAVE_ZUK = 69;

    /** Below this Zuk's set timer pauses. */
    public static final int ZUK_PAUSE_HP = 600;
    /** Below this Jad spawns and the set timer resumes. */
    public static final int ZUK_JAD_HP = 480;
    /** Below this Zuk enrages (attacks every 7 ticks instead of 10) and its four healers spawn. */
    public static final int ZUK_HEALER_HP = 240;

    public static final int ZUK_ATTACK_SPEED = 10;
    public static final int ZUK_ENRAGED_ATTACK_SPEED = 7;

    /** Ticks from entering wave 69 to the first ranger + mager set, and from one set's spawn to the next. */
    public static final int FIRST_SET_TICKS = 72;
    public static final int SET_INTERVAL_TICKS = 350;
    /** Added to the set timer when it resumes below {@link #ZUK_JAD_HP}. */
    public static final int SET_RESUME_TICKS = 175;

    /** The shield covers this many columns of rows {@link #LANE_Y} to {@link #SHIELD_MAX_Y}. */
    public static final int SHIELD_WIDTH = 5;
    public static final int LANE_Y = 14;
    public static final int SHIELD_MAX_Y = 16;
    /** Healer sparks land on rows {@link #LANE_Y} to this one; the blast reaches one row further. */
    public static final int SPARK_MAX_Y = 17;

    /** Tiles the four Zuk healers spawn on and stay on (solver coordinates). The 240 push timing is planned around them. */
    public static final int[] ZUK_HEALER_X = {16, 20, 30, 34};
    public static final int ZUK_HEALER_Y = 9;

    /** Jal-MejJak's animation when one of our attacks reaches it, hit or miss. */
    public static final int ZUK_HEALER_FLINCH_ANIMATION = 2869;
    /** Jal-MejJak's projectile: a heal when aimed at Zuk, a spark when aimed at a lane tile. */
    public static final int ZUK_HEALER_PROJECTILE = 660;

    private Arena() {
    }
}
