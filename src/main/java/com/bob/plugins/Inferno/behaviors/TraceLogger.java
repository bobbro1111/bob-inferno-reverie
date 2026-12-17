package com.bob.plugins.Inferno.behaviors;

import com.bob.plugins.Inferno.InfernoConfig;
import com.bob.plugins.Inferno.InfernoHelper;
import com.bob.plugins.Inferno.data.InfernoNpc;
import com.bob.plugins.Inferno.data.Potion;
import com.bob.plugins.Inferno.solver.SimMob;
import com.bob.plugins.Inferno.solver.TickPlan;
import com.bob.plugins.Inferno.state.GameState;
import com.bob.plugins.Inferno.state.GearSets;
import com.bob.plugins.Inferno.state.Spells;
import com.bob.plugins.Inferno.state.StateTracker;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.methods.container.impl.Inventory;
import net.runelite.api.gameval.ItemID;
import com.bob.plugins.Inferno.platform.Log;

/** The run's lines in the client log: [inferno-setup] once, [inferno-tick] every tick. Log scripts parse both. */
final class TraceLogger {
    private static final Log log = Log.get(InfernoBehavior.class);

    private final InfernoConfig config;
    private final StateTracker tracker;
    private final PrayerBehavior prayers;
    private final ActionDispatcher dispatcher;
    private int lastHp;

    TraceLogger(InfernoConfig config, StateTracker tracker, PrayerBehavior prayers, ActionDispatcher dispatcher) {
        this.config = config;
        this.tracker = tracker;
        this.prayers = prayers;
        this.dispatcher = dispatcher;
    }

    /** One line when a run starts: the build and everything the solver found to work with. */
    void setup(GameState s) {
        GameState.Gear g = s.gear();
        Spells.Choice ice = tracker.spells().ice();
        Spells.Choice blood = tracker.spells().blood();
        log.info("[inferno-setup] build={} | gear: weapon={} offhand={} mage={} tank={} shield={} blowpipeCarried={} blowpipeUsable={} boltSwap={} (ruby={} diamond={}) reach={}"
                        + " | spells: ice={} blood={} | doses: {} | free slots={} empty vials={} special={}%"
                        + " | config: bloodHeal={} blowpipeSpec={} (missing>={}) offTick={} brewAt={} alwaysOffensive={} leaveShield={} healerTiming={} pullMayCostShield={} restoreMagic={} magic={}/{} reserve: bastion={} stamina={} boostsForZuk={} leaveMager={} prayerMode={} | bolts: ruby={} diamond={} quiver={} | preset={} blowpipe={} runePouch={} bloodRunes={}",
                InfernoHelper.BUILD, tracker.gear().rangedWeapon(), tracker.gear().rangedOffhand(), g.mage(), g.tank(), g.shield(),
                Rv.has(GearSets.BLOWPIPES), g.blowpipe(), g.bolts(),
                Rv.has(GearSets.RUBY_BOLTS),
                Rv.has(GearSets.DIAMOND_BOLTS),
                g.rangedReach(), ice == null ? "none" : ice.spell(), blood == null ? "none (blood healing off)" : blood.spell(),
                dosesText(s), Inventory.emptySlotCount(), Inventory.count(ItemID.VIAL_EMPTY), s.specialEnergy(),
                config.bloodHeal(), config.blowpipeSpec(), config.blowpipeSpecMissingHp(), config.offTick(), config.brewAtHp(),
                config.alwaysOffensive(), config.leaveShield(), config.zukHealerTiming(), config.zukPullMayCostShield(), config.restoreMagic(),
                s.magic(), s.magicLevel(), config.bastionReserve(), config.staminaReserve(),
                config.boostDosesForZuk(), config.leaveMager(), config.prayerMode(),
                GearSets.rubyBolts(), GearSets.diamondBolts(), GearSets.quiver(), config.inventoryPreset(),
                config.blowpipe(), config.runePouch(), config.bloodRunes());
    }

    private static int shieldHp(GameState s) {
        for (SimMob m : s.mobs()) {
            if (m.type == InfernoNpc.SHIELD) {
                return m.hp;
            }
        }
        return 0;
    }

    private static String dosesText(GameState s) {
        StringBuilder sb = new StringBuilder();
        for (Potion p : Potion.values()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(p).append('=').append(s.doses(p));
        }
        return sb.toString();
    }

    /** One [inferno-tick] line per tick: what was observed, what was planned, what was sent. */
    void tick(GameState s, TickPlan plan) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("[inferno-tick] t=").append(s.tick()).append(" w=").append(s.wave());
        sb.append(" at=").append(s.player().x()).append(',').append(s.player().y());
        sb.append(" hp=").append(s.hp());
        if (lastHp > s.hp()) {
            sb.append("(-").append(lastHp - s.hp()).append(')');
        }
        lastHp = s.hp();
        sb.append(" pray=").append(s.prayer()).append(" run=").append(s.runEnergy() / 100).append(" cd=").append(s.attackDelay());
        sb.append(" | ");
        if (plan.moveTo != null) {
            sb.append("move ").append(plan.moveTo.x()).append(',').append(plan.moveTo.y());
        } else if (plan.target != null) {
            sb.append(plan.spell != null ? "cast " + plan.spell : "attack").append(' ').append(plan.target);
            if (plan.blowpipe) {
                sb.append(" blowpipe");
            }
            if (plan.bolts != null) {
                sb.append(' ').append(plan.bolts);
            }
            if (plan.special) {
                sb.append(" spec");
            }
        } else {
            sb.append(plan.holdPosition ? "hold" : "none");
        }
        sb.append(" gear=").append(plan.gear).append(plan.tank ? "+tank" : "");
        if (plan.drink != null) {
            sb.append(" drink=").append(plan.drink);
        }
        sb.append(" ovh=").append(plan.overhead).append('/').append(prayers.shownOverhead()).append(" (").append(plan.prayerReason).append(')');
        sb.append(" off=").append(plan.offensiveTier);
        sb.append(" on=").append(Rv.activePrayers());
        sb.append(" free=").append(Inventory.emptySlotCount());
        sb.append(" spec=").append(s.specialEnergy());
        if (s.magic() != s.magicLevel()) {
            sb.append(" mag=").append(s.magic()).append('/').append(s.magicLevel());
        }
        sb.append(" acts=").append(dispatcher.actionsLastTick()).append(" ms=").append(dispatcher.lastDispatchMillis());
        if (dispatcher.deferredSwaps() > 0) {
            sb.append(" deferred=").append(dispatcher.deferredSwaps());
        }
        sb.append(" task=").append(plan.task);
        GameState.Zuk z = s.zuk();
        if (z != null) {
            sb.append(" | zuk hp=").append(z.hp()).append(" fireIn=").append(z.fireIn()).append(" set=").append(z.setTimer())
                    .append(z.timerPaused() ? "P" : "").append(" shield=").append(z.shieldX()).append(z.shieldEast() ? "E" : "W")
                    .append(" frz=").append(z.shieldFrozen()).append(" shieldHp=").append(shieldHp(s))
                    .append(z.shieldAlive() ? "" : " DOWN");
        }
        for (GameState.JadAttack j : s.jadAttacks()) {
            sb.append(" | jad#").append(j.jadIndex()).append(' ').append(j.style()).append(" check=").append(j.checkTick());
        }
        if (!s.sparks().isEmpty()) {
            sb.append(" | sparks");
            for (GameState.Spark sp : s.sparks()) {
                sb.append(' ').append(sp.x()).append(',').append(sp.y()).append('@').append(sp.landTick());
            }
        }
        sb.append(" | mobs");
        for (SimMob m : s.mobs()) {
            sb.append(' ').append(m.type.name()).append('#').append(m.index).append('@').append(m.x).append(',').append(m.y);
            sb.append(" hp").append(m.hp).append(" d").append(m.attackDelay);
            if (m.frozen > 0) {
                sb.append(" f").append(m.frozen);
            }
            if (m.dying > 0) {
                sb.append(" dying").append(m.dying);
            }
            if (m.age > 0) {
                sb.append(" age").append(m.age);
            }
            if (m.digTime > 0) {
                sb.append(" dig").append(m.digTime);
            }
            if (m.scanPending) {
                sb.append(" scan:").append(m.scanned);
            }
            if (!m.onPlayer) {
                sb.append(" notOnUs");
            }
            if (m.npc != null && m.npc.getAnimation() >= 0) {
                sb.append(" a").append(m.npc.getAnimation());
            }
            sb.append(';');
        }
        log.info(sb.toString());
    }
}
