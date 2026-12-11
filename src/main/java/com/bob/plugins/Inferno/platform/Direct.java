package com.bob.plugins.Inferno.platform;

import dev.reverie.api.ApiContext;
import dev.reverie.api.Client;
import dev.reverie.api.methods.container.impl.Inventory;
import dev.reverie.api.methods.magic.Magic;
import dev.reverie.api.methods.magic.Spell;
import dev.reverie.api.methods.widget.WidgetActions;
import dev.reverie.api.wrappers.interactive.NPC;
import dev.reverie.api.wrappers.items.Item;
import dev.wenor.reverie.game.MenuInteractor;
import dev.wenor.reverie.game.MenuRequest;
import net.runelite.api.MenuAction;
import net.runelite.api.WorldView;
import net.runelite.api.widgets.Widget;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Client actions sent straight through the client's menu action handler, the way
 * {@code WidgetActions.fire} sends a prayer toggle: no mouse, about one client frame (20 ms) each.
 *
 * Why: an ordinary interaction (an item's Wield / Drink / Drop, an NPC's Attack) costs about 135 ms
 * even with menu manipulation on, and a spell cast about 600 ms, because they still go through a
 * mouse click. Nine of those do not fit in a 600 ms tick. Reverie's public API
 * only exposes the direct path for whole components (which is why prayers were fast), so this class
 * builds the same request for inventory slots, NPC options and spell-on-NPC, using the client's own
 * {@code MenuRequest} / {@code MenuInteractor.invokeNow}.
 *
 * Every method falls back to the ordinary (slow) interaction when the direct one cannot be built, and
 * says so once in the log.
 */
public final class Direct {
    private static final Log log = Log.get(Direct.class);
    private static final int INVENTORY_GROUP = 149;
    private static final int SPELLBOOK_GROUP = 218;
    private static final MenuAction[] NPC_OPTIONS = {
            MenuAction.NPC_FIRST_OPTION, MenuAction.NPC_SECOND_OPTION, MenuAction.NPC_THIRD_OPTION,
            MenuAction.NPC_FOURTH_OPTION, MenuAction.NPC_FIFTH_OPTION,
    };

    private static final Map<String, Integer> spellComponents = new HashMap<>();
    private static volatile boolean broken;
    private static boolean warnedItem;
    private static boolean warnedNpc;
    private static boolean warnedSpell;

    private Direct() {
    }

    /** False once the client's internal classes turned out to be missing: everything then uses the slow path. */
    public static boolean available() {
        return !broken;
    }

    private static String strip(String s) {
        return s == null ? "" : s.replaceAll("<[^>]*>", "").trim();
    }

    private static int worldView() {
        WorldView view = ApiContext.client().getTopLevelWorldView();
        return view == null ? -1 : view.getId();
    }

    /** Runs on the game thread and reports whether the request was sent. */
    private static boolean onGameThread(Supplier<Boolean> body) {
        if (broken) {
            return false;
        }
        try {
            Boolean sent = Client.getOnGameThread(() -> {
                try {
                    return body.get();
                } catch (LinkageError e) {
                    broken = true;
                    log.error("Direct actions are not available in this client build ({}); using ordinary clicks, which are too slow for a full tick", e.toString());
                    return false;
                } catch (RuntimeException e) {
                    log.warn("Direct action failed: {}", e.toString());
                    return false;
                }
            });
            return sent != null && sent;
        } catch (LinkageError e) {
            broken = true;
            log.error("Direct actions are not available in this client build ({}); using ordinary clicks, which are too slow for a full tick", e.toString());
            return false;
        } catch (RuntimeException e) {
            log.warn("Direct action failed: {}", e.toString());
            return false;
        }
    }

    // ---- run orb ----

    /** The minimap's run orb: interface 160, component 28, its only action "Toggle Run". */
    private static final int RUN_ORB = (160 << 16) | 28;
    private static boolean warnedRun;

    /**
     * Toggles run without the mouse. Walking.toggleRun() is a real click on the orb (about 120 ms and a
     * cursor move each), and the Zuk wave toggles run hundreds of times. It is the fallback only.
     */
    public static boolean toggleRun() {
        boolean sent = false;
        if (!broken) {
            try {
                sent = WidgetActions.fire(RUN_ORB, "Toggle Run");
            } catch (LinkageError e) {
                broken = true;
                log.error("Direct actions are not available in this client build ({}); using ordinary clicks, which are too slow for a full tick", e.toString());
            } catch (RuntimeException e) {
                log.warn("Direct run toggle failed: {}", e.toString());
            }
        }
        if (sent) {
            return true;
        }
        if (!warnedRun) {
            warnedRun = true;
            log.warn("The run orb (component 160:28, action \"Toggle Run\") could not be fired directly; falling back to a mouse click on it");
        }
        return dev.reverie.api.methods.walking.impl.Walking.toggleRun();
    }

    // ---- inventory items ----

    private static MenuRequest itemRequest(int slot, int itemId, String[] wanted) {
        Widget root = WidgetActions.get(INVENTORY_GROUP, 0);
        Widget child = root == null ? null : WidgetActions.childForItem(root, itemId, slot);
        if (child == null) {
            child = root == null ? null : WidgetActions.child(root, slot);
        }
        if (child == null || child.getItemId() != itemId) {
            return null;
        }
        String[] actions = child.getActions();
        if (actions == null) {
            return null;
        }
        for (String want : wanted) {
            for (int i = 0; i < actions.length; i++) {
                if (actions[i] != null && strip(actions[i]).equalsIgnoreCase(want)) {
                    int op = i + 1;
                    String name = child.getName() == null ? "" : child.getName();
                    return new MenuRequest(actions[i], name, op > 5 ? MenuAction.CC_OP_LOW_PRIORITY : MenuAction.CC_OP,
                            op, child.getIndex(), child.getId(), child.getItemId(), worldView());
                }
            }
        }
        return null;
    }

    /**
     * Uses the first of {@code actions} the carried item has ("Wield", "Wear", "Equip" / "Drink" /
     * "Drop"). False when the item is not carried.
     */
    public static boolean item(int itemId, String... actions) {
        Item item = Inventory.get(itemId);
        if (item == null) {
            return false;
        }
        int slot = item.getSlot();
        boolean sent = onGameThread(() -> {
            if (ApiContext.client().isWidgetSelected()) {
                return false; // a spell or item is selected: the option would be "Use ... ->"
            }
            MenuRequest request = itemRequest(slot, itemId, actions);
            if (request == null) {
                return false;
            }
            MenuInteractor.invokeNow(request);
            return true;
        });
        if (sent) {
            return true;
        }
        if (!warnedItem) {
            warnedItem = true;
            log.warn("Item {} could not be used directly; clicking it instead (about 135 ms). Further fallbacks are not logged", itemId);
        }
        for (String action : actions) {
            if (item.hasAction(action)) {
                return item.interact(action);
            }
        }
        return item.interact(actions[0]);
    }

    // ---- NPCs ----

    private static int optionIndex(NPC npc, String action) {
        String[] actions = npc.getActions();
        if (actions == null) {
            return -1;
        }
        for (int i = 0; i < actions.length && i < NPC_OPTIONS.length; i++) {
            if (actions[i] != null && strip(actions[i]).equalsIgnoreCase(action)) {
                return i;
            }
        }
        return -1;
    }

    /** The NPC's option {@code action} ("Attack"). */
    public static boolean npc(NPC npc, String action) {
        int option = optionIndex(npc, action);
        int index = npc.getIndex();
        String name = npc.getName() == null ? "" : npc.getName();
        int view = npc.getWorldViewId();
        boolean sent = option >= 0 && onGameThread(() -> {
            if (ApiContext.client().isWidgetSelected()) {
                return false;
            }
            MenuInteractor.invokeNow(new MenuRequest(action, name, NPC_OPTIONS[option], index, 0, 0, -1, view));
            return true;
        });
        if (sent) {
            return true;
        }
        if (!warnedNpc) {
            warnedNpc = true;
            log.warn("'{}' on {} could not be sent directly (option index {}); clicking instead. Further fallbacks are not logged", action, name, option);
        }
        return npc.interact(action);
    }

    // ---- spells ----

    /** The spellbook component whose name is the spell's, looked up in the open client rather than taken from a table. */
    private static Integer spellComponent(Spell spell) {
        String wanted = String.valueOf(spell).replace('_', ' ').trim();
        Integer known = spellComponents.get(wanted);
        if (known != null) {
            return known;
        }
        for (int child = 0; child < 220; child++) {
            Widget w = WidgetActions.get(SPELLBOOK_GROUP, child);
            if (w != null && strip(w.getName()).equalsIgnoreCase(wanted)) {
                spellComponents.put(wanted, w.getId());
                log.info("Spell '{}' is spellbook component {}:{} (id {})", wanted, SPELLBOOK_GROUP, child, w.getId());
                return w.getId();
            }
        }
        return null;
    }

    /**
     * Selects the spell and casts it on the NPC inside one client frame. Falls back to
     * {@code Magic.castSpellOn}, which clicks the spellbook with the mouse.
     */
    public static boolean castOn(Spell spell, NPC npc) {
        int index = npc.getIndex();
        String name = npc.getName() == null ? "" : npc.getName();
        int view = npc.getWorldViewId();
        boolean sent = onGameThread(() -> {
            Integer component = spellComponent(spell);
            if (component == null) {
                return false;
            }
            net.runelite.api.Client client = ApiContext.client();
            String spellName = String.valueOf(spell);
            MenuInteractor.invokeNow(new MenuRequest("Cast", spellName, MenuAction.WIDGET_TARGET, 0, -1, component, -1, worldView()));
            if (!client.isWidgetSelected()) {
                return false; // the selection did not take: let the ordinary cast do it
            }
            MenuInteractor.invokeNow(new MenuRequest("Cast", spellName + " -> " + name, MenuAction.WIDGET_TARGET_ON_NPC, index, 0, 0, -1, view));
            return true;
        });
        if (sent) {
            return true;
        }
        if (!warnedSpell) {
            warnedSpell = true;
            log.warn("{} could not be cast directly; using the spellbook click instead (about 600 ms). Further fallbacks are not logged", spell);
        }
        return Magic.castSpellOn(spell, npc);
    }
}
