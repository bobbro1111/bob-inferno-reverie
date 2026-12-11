package com.bob.plugins.Inferno.behaviors;

import com.bob.plugins.Inferno.InfernoConfig;
import com.bob.plugins.Inferno.InfernoHelper;
import com.bob.plugins.Inferno.TaskTracker;
import com.bob.plugins.Inferno.platform.Coord;
import com.bob.plugins.Inferno.platform.Log;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.container.impl.bank.Bank;
import dev.reverie.api.methods.dialogues.Dialogues;
import dev.reverie.api.methods.interactive.GameObjects;
import dev.reverie.api.methods.interactive.NPCs;
import dev.reverie.api.methods.walking.impl.Walking;
import dev.reverie.api.wrappers.interactive.GameObject;
import dev.reverie.api.wrappers.interactive.NPC;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.ObjectID;

/**
 * Geared up outside the Inferno: sacrifice the Fire cape if the Inferno is still locked (and the config
 * allows it), then jump in.
 *
 * TODO test cape sacrifice dialog
 */
public class EnterBehavior {
    private static final Log log = Log.get(EnterBehavior.class);
    private static final Integer[] KET_KEH_IDS = {NpcID.INFERNO_MASTER, NpcID.INFERNO_MASTER_1OP, NpcID.INFERNO_MASTER_2OP};
    /** Tiles from InfernoHelper.ENTRANCE at which the entrance is used instead of walking on. */
    private static final int CLOSE_ENOUGH = 4;
    private static final int NPC_REACH = 8;

    private final InfernoConfig config;
    private final BankingBehavior banking;
    private boolean warnedNoEntrance;

    public EnterBehavior(InfernoConfig config, BankingBehavior banking) {
        this.config = config;
        this.banking = banking;
    }

    public boolean applies() {
        return !InfernoHelper.inInferno() && !config.prayerOnly() && banking.ready();
    }

    /** One step. Returns the milliseconds to wait before the next step. */
    public int enter() {
        Coord here = Rv.playerWorld();
        if (here == null) {
            return 600;
        }
        if (Bank.isOpen()) {
            Bank.close();
            return 600;
        }
        if (Dialogues.areOptionsAvailable()
                && Dialogues.chooseFirstOption("Yes, I want to sacrifice my cape.", "Yes, sacrifice my cape", "Yes")) {
            return 600;
        }
        if (!InfernoHelper.unlocked()) {
            return sacrifice(here);
        }
        TaskTracker.set("Entering the Inferno");
        // Walk to the tile next to the entrance first, then use the entrance itself
        if (here.distanceTo(InfernoHelper.ENTRANCE) > CLOSE_ENOUGH) {
            Walking.walk(Rv.tile(InfernoHelper.ENTRANCE));
            return 600;
        }
        GameObject entrance = GameObjects.closest(ObjectID.INFERNO_ENTRANCE_OP);
        if (entrance == null) {
            if (!warnedNoEntrance) {
                warnedNoEntrance = true;
                log.warn("At {} but no object {} (INFERNO_ENTRANCE_OP) is in view", here, ObjectID.INFERNO_ENTRANCE_OP);
            }
            TaskTracker.set("Inferno entrance not found");
            return 1200;
        }
        banking.reset();
        log.info("Jumping into the Inferno");
        entrance.interact("Jump-in");
        return 2400;
    }

    private int sacrifice(Coord here) {
        if (!config.sacrificeCape()) {
            TaskTracker.set("Inferno locked: enable 'Sacrifice Fire cape' or sacrifice it yourself");
            return 1200;
        }
        if (!Inventory.contains(ItemID.TZHAAR_CAPE_FIRE)) {
            TaskTracker.set("No Fire cape to sacrifice");
            return 1200;
        }
        TaskTracker.set("Sacrificing the Fire cape");
        if (Dialogues.canContinue()) {
            Dialogues.continueDialogue();
            return 600;
        }
        NPC ketKeh = NPCs.closest(KET_KEH_IDS);
        Coord at = ketKeh == null ? null : Rv.coord(ketKeh.getTile());
        if (at == null || here.distanceTo(at) > NPC_REACH) {
            Walking.walk(Rv.tile(at != null ? at : InfernoHelper.ENTRANCE));
            return 600;
        }
        for (String action : new String[] {"Sacrifice-cape", "Sacrifice", "Talk-to"}) {
            if (ketKeh.hasAction(action)) {
                ketKeh.interact(action);
                break;
            }
        }
        return 1800;
    }
}
