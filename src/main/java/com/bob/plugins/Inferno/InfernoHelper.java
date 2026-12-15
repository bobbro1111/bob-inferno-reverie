package com.bob.plugins.Inferno;

import dev.reverie.api.Client;
import dev.reverie.api.methods.settings.PlayerSettings;
import com.bob.plugins.Inferno.platform.Rv;
import com.bob.plugins.Inferno.platform.Coord;
import net.runelite.api.gameval.VarbitID;

public final class InfernoHelper {

    /** Printed in the log when a run starts ("[inferno-setup] build=..."), so a log can be matched to its code. */
    public static final String BUILD = "23-r6 (r5 Zuk fixes; empty quiver reloads from the other bolts, stalled attack reported, bolt counts logged)";

    /** Map region of the Inferno arena (template space). */
    public static final int INFERNO_REGION = 9043;

    /** Next to the Inferno entrance in Mor Ul Rek. */
    public static final Coord ENTRANCE = new Coord(2496, 5114, 0);

    /** The bank chest in Mor Ul Rek (ObjectID.TZHAAR_BANK_CHEST). */
    public static final Coord BANK_CHEST = new Coord(2544, 5141, 0);

    private InfernoHelper() {
    }

    public static boolean inInferno() {
        Coord here = Rv.playerTemplate();
        if (here == null) {
            return false;
        }
        return here.regionId() == INFERNO_REGION || (Client.isDynamicRegion() && PlayerSettings.getBitValue(VarbitID.PLAYER_IN_INFERNO) > 0);
    }

    /** The Fire cape has been sacrificed, so the entrance can be used. */
    public static boolean unlocked() {
        return PlayerSettings.getBitValue(VarbitID.INFERNO_SACRIFICED_FIRECAPE) > 0;
    }
}
