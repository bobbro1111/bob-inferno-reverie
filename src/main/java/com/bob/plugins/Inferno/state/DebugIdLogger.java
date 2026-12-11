package com.bob.plugins.Inferno.state;

import com.bob.plugins.Inferno.data.InfernoNpc;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.SpotanimID;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.methods.interactive.GraphicsObjects;
import dev.reverie.api.wrappers.graphics.GraphicsObject;
import dev.reverie.api.wrappers.graphics.Projectile;
import dev.reverie.api.wrappers.interactive.Entity;
import dev.reverie.api.wrappers.interactive.NPC;
import com.bob.plugins.Inferno.platform.Log;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Logs, once each, every NPC id, projectile id, spot animation id and NPC animation seen inside the
 * Inferno that the plugin has no entry for. Search the log for "[inferno-id]".
 */
public final class DebugIdLogger {
    private static final Log log = Log.get(DebugIdLogger.class);

    private static final Set<Integer> KNOWN_PROJECTILES = Set.of(
            SpotanimID.INFERNO_ZUK_PROJECTILE, SpotanimID.INFERNO_ZEK_PROJECTILE, SpotanimID.INFERNO_XIL_PROJECTILE,
            SpotanimID.INFERNO_SPLITTER_RANGE, SpotanimID.INFERNO_BABYSPLITTER_RANGE, SpotanimID.INFERNO_SPLITTER_MAGE,
            SpotanimID.INFERNO_BABYSPLITTER_MAGE, SpotanimID.INFERNO_HARPIE_PROJ, SpotanimID.INFERNO_BABYSPLITTER_MAGE_BIG,
            SpotanimID.INFERNO_BABYSPLITTER_MAGE_BIGGEST, SpotanimID.INFERNO_ZUK_PROJECTILE_SMALL, SpotanimID.INFERNO_ZUK_PROJECTILE_MID,
            SpotanimID.INFERNO_ZUK_PROJECTILE_MID_SHORT, SpotanimID.INFERNO_ZUK_PROJECTILE_GIGANTIC,
            SpotanimID.ICE_BARRAGE_TRAVEL, SpotanimID.ICE_BURST_TRAVEL, SpotanimID.ICE_BLITZ_TRAVEL, SpotanimID.ICE_RUSH_TRAVEL);

    private static final Set<Integer> KNOWN_EFFECTS = Set.of(
            SpotanimID.ICE_BARRAGE_IMPACT, SpotanimID.ICE_BURST_IMPACT, SpotanimID.ICE_BLITZ_IMPACT, SpotanimID.ICE_RUSH_IMPACT,
            SpotanimID.ICE_BARRAGE_IMPACT_LONG, SpotanimID.ICE_BARRAGE_IMPACT_SHORT);

    /** Idle, walk, defend and death animations that are named in the tables. */
    private static final Set<Integer> KNOWN_ANIMATIONS = Set.of(
            AnimationID.JALNIB_WALK, AnimationID.JALNIB_READY, AnimationID.JALNIB_DEFEND, AnimationID.JALNIB_DEATH,
            AnimationID.JALMEJRAH_READY, AnimationID.JALMEJRAH_DEFEND, AnimationID.JALMEJRAH_DEATH,
            AnimationID.JALAK_DEATH, AnimationID.JALAK_DEFEND, AnimationID.JALAK_READY, AnimationID.JALAK_WALK,
            AnimationID.JALTOKJAD_WALK, AnimationID.JALTOKJAD_READY, AnimationID.JALTOKJAD_DEFEND, AnimationID.JALTOKJAD_DEATH,
            AnimationID.JALIMKOT_READY, AnimationID.JALIMKOT_WALK, AnimationID.JALIMKOT_DEFEND, AnimationID.JALIMKOT_DEATH,
            AnimationID.JALIMKOT_DIGDOWN, AnimationID.JALIMKOT_DIGUP,
            AnimationID.JALXIL_READY, AnimationID.JALXIL_WALK, AnimationID.JALXIL_DEATH, AnimationID.JALXIL_DEFEND,
            AnimationID.JALAKXIL_WALK, AnimationID.JALAKXIL_READY, AnimationID.JALAKXIL_RESURRECT, AnimationID.JALAKXIL_DEATH,
            AnimationID.ZUK_DEATH, AnimationID.ZUK_SPAWN, AnimationID.ZUK_IDLE, AnimationID.ZUK_DEFEND, AnimationID.ZUK_SPAWN_NO_ROCK);

    private final Set<Integer> npcs = new HashSet<>();
    private final Set<Integer> projectiles = new HashSet<>();
    private final Set<Integer> effects = new HashSet<>();
    private final Set<Long> animations = new HashSet<>();

    public void reset() {
        npcs.clear();
        projectiles.clear();
        effects.clear();
        animations.clear();
    }

    private static String describe(Entity entity) {
        if (entity instanceof NPC) {
            return entity.getName() + " (npc " + entity.getId() + ")";
        }
        return entity == null ? "none" : entity.getName();
    }

    /** Called once per game tick while inside the Inferno. */
    public void scan(List<NPC> npcList, List<Projectile> projectileList, ArenaGrid grid, int wave, int tick) {
        for (NPC npc : npcList) {
            int id = npc.getId();
            InfernoNpc type = InfernoNpc.of(id);
            if (type == null) {
                if (npcs.add(id)) {
                    log.info("[inferno-id] wave {} tick {}: unrecognised NPC id={} name='{}' at {} size={}",
                            wave, tick, id, npc.getName(), Rv.npcTemplate(npc), npc.getSize());
                }
                continue;
            }
            for (int effect : Rv.spotAnimations(npc)) {
                if (!KNOWN_EFFECTS.contains(effect) && effects.add(effect)) {
                    log.info("[inferno-id] wave {} tick {}: spot animation id={} on {} (npc {})", wave, tick, effect, type.label, id);
                }
            }
        }
        for (Projectile p : projectileList) {
            int id = p.getId();
            if (!KNOWN_PROJECTILES.contains(id) && projectiles.add(id)) {
                log.info("[inferno-id] wave {} tick {}: projectile id={} from {} to {} target tile {} lands in {} tick(s)",
                        wave, tick, id, describe(p.getOriginEntity()), describe(p.getTargetEntity()),
                        Rv.template(p.getTargetTile()), StateTracker.ticksLeft(p));
            }
        }
        for (GraphicsObject e : GraphicsObjects.all()) {
            int id = e.getId();
            if (!KNOWN_EFFECTS.contains(id) && effects.add(id)) {
                log.info("[inferno-id] wave {} tick {}: world spot animation id={} at {}", wave, tick, id, Rv.template(e.getTile()));
            }
        }
    }

    /** Called for every NPC animation change inside the Inferno. */
    public void animation(int npcId, int animation, int wave, int tick) {
        if (animation < 0) {
            return;
        }
        InfernoNpc type = InfernoNpc.of(npcId);
        if (type == null || type.attackAnimation(animation) || KNOWN_ANIMATIONS.contains(animation)) {
            return;
        }
        if (animations.add(((long) npcId << 32) | animation)) {
            log.info("[inferno-id] wave {} tick {}: {} (npc {}) played animation id={} that the plugin has no entry for",
                    wave, tick, type.label, npcId, animation);
        }
    }
}
