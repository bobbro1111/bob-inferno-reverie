package com.bob.plugins.Inferno;

import com.bob.plugins.Inferno.data.BoltChoice;
import com.bob.plugins.Inferno.data.ExtraItem;
import com.bob.plugins.Inferno.data.InfernoMode;
import com.bob.plugins.Inferno.data.InventoryPreset;
import com.bob.plugins.Inferno.data.PrayerMode;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Settings. Reverie has no config annotations, so the values live in a properties file
 * (~/reverie/bob-inferno/config.properties) and are edited in {@link InfernoConfigDialog} at start-up.
 * Loadouts are item ids per slot ("WEAPON:11785,SHIELD:21000,..."), see platform.Loadout.
 */
public class InfernoConfig {

    /** One editable setting, for the dialog and the properties file. */
    public static final class Option {
        public final String section;
        public final String key;
        public final String label;
        public final String tooltip;
        /** "bool", "int", "text", "loadout", "mode", "prayerMode", "preset" or "bolts". */
        public final String kind;

        Option(String section, String key, String label, String tooltip, String kind) {
            this.section = section;
            this.key = key;
            this.label = label;
            this.tooltip = tooltip;
            this.kind = kind;
        }
    }

    public static final Option[] OPTIONS = {
            new Option("General", "mode", "Mode", "Full auto plays the Inferno. Prayer only handles overheads and offensive prayers while you move, eat and attack.", "mode"),
            new Option("General", "prayerMode", "Prayer mode", "1-tick flick: prayers are switched off and on inside every tick, so they never drain. Lazy: overhead only on ticks something attacks (drains).", "prayerMode"),
            new Option("General", "stopOnCape", "Stop on cape", "Stop the plugin once the Inferno has been completed.", "bool"),
            new Option("General", "stopOnDeath", "Stop on death", "Stop the plugin after dying instead of re-gearing and going back in.", "bool"),
            new Option("General", "sacrificeCape", "Sacrifice Fire cape", "If the Inferno is not unlocked yet, withdraw a Fire cape and sacrifice it to TzHaar-Ket-Keh. The cape is destroyed.", "bool"),
            new Option("Gear", "rangedLoadout", "Ranged loadout", "Equipment worn for ranged attacks (crossbow / bow set), as SLOT:id entries. Worn when entering. Wear the set and press its Use worn button to fill this in.", "loadout"),
            new Option("Gear", "mageLoadout", "Mage loadout", "Equipment worn for ice and blood spells, as SLOT:id entries. Its pieces are carried in the inventory.", "loadout"),
            new Option("Gear", "tankLoadout", "Tank loadout (optional)", "Helmet / body / legs worn for single ticks a ranged or melee hit gets past the overhead (e.g. Justiciar), as SLOT:id entries. Leave empty for none.", "loadout"),
            new Option("Gear", "weaponRange", "Weapon range (if unknown)", "Attack range used when the ranged weapon is not one the plugin knows (rune / dragon crossbow 7, Armadyl / Zaryte 8, twisted bow / bowfa 10).", "int"),
            new Option("Supplies", "brews", "Saradomin brews", "Saradomin brew(4) to withdraw.", "int"),
            new Option("Supplies", "restores", "Super restores", "Super restore(4) to withdraw.", "int"),
            new Option("Supplies", "bastions", "Bastion potions", "Bastion potion(4) to withdraw.", "int"),
            new Option("Supplies", "rangingPotions", "Ranging potions", "Ranging potion(4) to withdraw, for accounts without bastion potions. Drunk like bastion doses; bastion goes first when both are carried.", "int"),
            new Option("Supplies", "staminas", "Stamina potions", "Stamina potion(4) to withdraw.", "int"),
            new Option("Supplies", "extendedStaminas", "Extended stamina potions", "Extended stamina potion(4) to withdraw (40 run energy a dose). Counted together with stamina potions for the reserve.", "int"),
            new Option("Supplies", "brewAtHp", "Brew at hitpoints", "Drink a brew at or below this many hitpoints. 0 = automatic (55, or 72 below 70 Defence).", "int"),
            new Option("Supplies", "bastionReserve", "Bastion doses kept for waves 68-69", "Bastion / ranging doses not touched before wave 68 (half of them are kept through wave 68 for Zuk). Default 4.", "int"),
            new Option("Supplies", "boostDosesForZuk", "Ranged boost doses saved for Zuk", "Bastion / ranging doses not drunk before wave 69. Default 4 (one full potion). The larger of this and the reserve above applies.", "int"),
            new Option("Supplies", "staminaReserve", "Stamina doses kept for waves 68-69", "Stamina doses not touched before wave 68 (one may go on wave 68, the rest are for Zuk). Default 4.", "int"),
            new Option("Inventory", "inventoryPreset", "Inventory preset", "Safe (optimal) switches on Charged blowpipe, Rune pouch, Blood runes (500), Blood spell healing and Rigour / Augury every tick. None switches the three inventory items off again and leaves the solver options as they are. The switches themselves are what is used and saved: change any of them afterwards.", "preset"),
            new Option("Inventory", "blowpipe", "Charged blowpipe (highly recommended)", "Withdraw a charged Toxic blowpipe (12926). Takes one slot; with a shield worn it also needs one free slot before it can be equipped. Not added when the ranged loadout already wears a blowpipe.", "bool"),
            new Option("Inventory", "runePouch", "Rune pouch", "Withdraw a Rune pouch (12791). It is only withdrawn: fill it yourself beforehand with the runes for your ice spell. Takes one slot.", "bool"),
            new Option("Inventory", "extraBolts", "Additional bolts", "A second bolt type for the inventory, next to the one in the ranged loadout's ammo slot. With ruby and diamond bolts both carried the plugin swaps between them. Takes one slot.", "bolts"),
            new Option("Inventory", "extraBoltAmount", "Additional bolts: amount", "How many of the additional bolts to withdraw.", "int"),
            new Option("Inventory", "bloodRunes", "Blood runes for blood spells (highly recommended)", "Withdraw a stack of Blood runes for blood spell healing. Takes one slot. Not needed when your rune pouch already holds them.", "bool"),
            new Option("Inventory", "bloodRuneAmount", "Blood runes: amount", "How many Blood runes to withdraw.", "int"),
            new Option("Inventory", "extraItems", "Extra items (advanced)", "Other inventory items as id:amount, comma separated, for anything the options above do not cover: 27281:1 (divine rune pouch), 560:3000 (death runes). Stackable items (bolts, runes) are detected and take one slot; add :s to force it. An item listed here overrides the same item from the options above.", "text"),
            new Option("Solver", "bloodHeal", "Blood spell healing", "Cast a blood spell instead of shooting when the monsters left cannot hurt you, and on bunched Jad healers.", "bool"),
            new Option("Solver", "alwaysOffensive", "Rigour / Augury every tick", "1-tick flicking only: keep Rigour (Augury in the mage set) flicked on every tick a monster is alive, for the +25% Defence, instead of only on your own attack ticks. Two more actions per tick.", "bool"),
            new Option("Solver", "blowpipeSpec", "Blowpipe special to heal", "With 50% special energy and hitpoints missing, switch to the blowpipe and use its special attack (heals half the damage dealt) on any monster within 5 tiles that has 15+ hitpoints left (not nibblers). On the Jad and Zuk waves only on a target the blowpipe was being used on anyway. Needs a free inventory slot when a shield is worn.", "bool"),
            new Option("Solver", "blowpipeSpecMissingHp", "Blowpipe special: missing hitpoints", "Use the blowpipe special once at least this many hitpoints are missing. 0 = automatic (20).", "int"),
            new Option("Solver", "sparkEvasion", "Dodge Zuk healer sparks", "Read the sparks in the air and fight Zuk's healers from the rows sparks cannot reach.", "bool"),
            new Option("Solver", "offTick", "Off-tick same-tick stacks", "When a meleer, ranger or mager are due to attack on the same tick, step off for one tick (behind a pillar, out of melee reach, or under the meleer) so they attack a tick apart.", "bool"),
            new Option("Solver", "leaveShield", "Zuk: leave shield between attacks", "Crossbow / blowpipe builds step out from behind the shield between Zuk's attacks to reach sets, Jad and healers, and are back for the tick that counts. Turn off to stay behind the shield at all times.", "bool"),
            new Option("Solver", "leaveMager", "Zuk: leave set mager alive", "Keep a set mager that is on us alive under Protect from Magic instead of killing it. The set timer does not pause for it.", "bool"),
            new Option("Solver", "zukHealerTiming", "Zuk: time the push below 240", "The shot that takes Zuk below 240 waits (up to 150 ticks in all) for the shield to be where all four healers can be tagged from behind it within about ten ticks. Off = push as soon as the set is dead.", "bool"),
            new Option("Solver", "zukPullMayCostShield", "Zuk: a pull may cost one shield hit", "A set mob whose pull would put it on the other one's attack tick is pulled a tick or two later, even when that lets it hit the shield once more (at most twice per mob, never with the shield below 250). Off = a pull only waits when that costs the shield nothing.", "bool"),
            new Option("Solver", "restoreMagic", "Restore drained Magic", "Sip a super restore when brews have drained Magic by 18 or more, so Ice burst and Blood blitz stay castable. A bastion dose hides the same drain on Ranged. Six doses are always kept back.", "bool"),
            new Option("Debug", "tileMarkers", "Tile markers", "Mark the solver's goal tile, the shield's safe span and spark danger tiles in the world.", "bool"),
            new Option("Debug", "tickTrace", "Log tick trace", "Write one [inferno-tick] line per game tick to the client log: position, hitpoints, the plan, the overhead and every monster's tracked state. Needed to diagnose a run afterwards.", "bool"),
            new Option("Debug", "debugIds", "Log unknown ids", "Log every NPC, projectile, spot animation and animation id seen in the Inferno that the plugin has no entry for (search the log for [inferno-id]).", "bool"),
    };

    /** The option with this key. */
    static Option option(String key) {
        for (Option o : OPTIONS) {
            if (o.key.equals(key)) {
                return o;
            }
        }
        throw new IllegalArgumentException(key);
    }

    private InfernoMode mode = InfernoMode.FULL_AUTO;
    private PrayerMode prayerMode = PrayerMode.ONE_TICK;
    private boolean stopOnCape = true;
    private boolean stopOnDeath = true;
    private boolean sacrificeCape = false;
    private String rangedLoadout = "";
    private String mageLoadout = "";
    private String tankLoadout = "";
    private int weaponRange = 7;
    private int brews = 14;
    private int restores = 5;
    private int bastions = 2;
    private int rangingPotions = 0;
    private int staminas = 2;
    private int extendedStaminas = 0;
    private String extraItems = "";
    private InventoryPreset inventoryPreset = InventoryPreset.NONE;
    private boolean blowpipe = false;
    private boolean runePouch = false;
    private BoltChoice extraBolts = BoltChoice.NONE;
    private int extraBoltAmount = 500;
    private boolean bloodRunes = false;
    private int bloodRuneAmount = 500;
    private int brewAtHp = 0;
    private int bastionReserve = 4;
    private int boostDosesForZuk = 4;
    private int staminaReserve = 4;
    private boolean bloodHeal = true;
    private boolean alwaysOffensive = true;
    private boolean blowpipeSpec = true;
    private int blowpipeSpecMissingHp = 0;
    private boolean sparkEvasion = true;
    private boolean offTick = true;
    private boolean leaveShield = true;
    private boolean leaveMager = false;
    private boolean zukHealerTiming = true;
    private boolean zukPullMayCostShield = true;
    private boolean restoreMagic = true;
    private boolean tileMarkers = true;
    private boolean tickTrace = true;
    private boolean debugIds = true;

    public static Path file() {
        return Paths.get(System.getProperty("user.home"), "reverie", "bob-inferno", "config.properties");
    }

    /** The current value of a setting as text. */
    public String get(String key) {
        switch (key) {
            case "mode":
                return mode.name();
            case "prayerMode":
                return prayerMode.name();
            case "stopOnCape":
                return String.valueOf(stopOnCape);
            case "stopOnDeath":
                return String.valueOf(stopOnDeath);
            case "sacrificeCape":
                return String.valueOf(sacrificeCape);
            case "rangedLoadout":
                return rangedLoadout;
            case "mageLoadout":
                return mageLoadout;
            case "tankLoadout":
                return tankLoadout;
            case "weaponRange":
                return String.valueOf(weaponRange);
            case "brews":
                return String.valueOf(brews);
            case "restores":
                return String.valueOf(restores);
            case "bastions":
                return String.valueOf(bastions);
            case "rangingPotions":
                return String.valueOf(rangingPotions);
            case "staminas":
                return String.valueOf(staminas);
            case "extendedStaminas":
                return String.valueOf(extendedStaminas);
            case "extraItems":
                return extraItems;
            case "inventoryPreset":
                return inventoryPreset.name();
            case "blowpipe":
                return String.valueOf(blowpipe);
            case "runePouch":
                return String.valueOf(runePouch);
            case "extraBolts":
                return extraBolts.name();
            case "extraBoltAmount":
                return String.valueOf(extraBoltAmount);
            case "bloodRunes":
                return String.valueOf(bloodRunes);
            case "bloodRuneAmount":
                return String.valueOf(bloodRuneAmount);
            case "brewAtHp":
                return String.valueOf(brewAtHp);
            case "bastionReserve":
                return String.valueOf(bastionReserve);
            case "boostDosesForZuk":
                return String.valueOf(boostDosesForZuk);
            case "staminaReserve":
                return String.valueOf(staminaReserve);
            case "bloodHeal":
                return String.valueOf(bloodHeal);
            case "alwaysOffensive":
                return String.valueOf(alwaysOffensive);
            case "blowpipeSpec":
                return String.valueOf(blowpipeSpec);
            case "blowpipeSpecMissingHp":
                return String.valueOf(blowpipeSpecMissingHp);
            case "sparkEvasion":
                return String.valueOf(sparkEvasion);
            case "offTick":
                return String.valueOf(offTick);
            case "leaveShield":
                return String.valueOf(leaveShield);
            case "leaveMager":
                return String.valueOf(leaveMager);
            case "zukHealerTiming":
                return String.valueOf(zukHealerTiming);
            case "zukPullMayCostShield":
                return String.valueOf(zukPullMayCostShield);
            case "restoreMagic":
                return String.valueOf(restoreMagic);
            case "tileMarkers":
                return String.valueOf(tileMarkers);
            case "tickTrace":
                return String.valueOf(tickTrace);
            case "debugIds":
                return String.valueOf(debugIds);
            default:
                return "";
        }
    }

    private static int number(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Sets a setting from text; a value that does not parse leaves it unchanged. */
    public void set(String key, String value) {
        if (value == null) {
            return;
        }
        switch (key) {
            case "mode":
                try {
                    mode = InfernoMode.valueOf(value.trim());
                } catch (IllegalArgumentException ignored) {
                    // keep the current mode
                }
                break;
            case "prayerMode":
                try {
                    prayerMode = PrayerMode.valueOf(value.trim());
                } catch (IllegalArgumentException ignored) {
                    // keep the current mode
                }
                break;
            case "stopOnCape":
                stopOnCape = Boolean.parseBoolean(value.trim());
                break;
            case "stopOnDeath":
                stopOnDeath = Boolean.parseBoolean(value.trim());
                break;
            case "sacrificeCape":
                sacrificeCape = Boolean.parseBoolean(value.trim());
                break;
            case "rangedLoadout":
                rangedLoadout = value.trim();
                break;
            case "mageLoadout":
                mageLoadout = value.trim();
                break;
            case "tankLoadout":
                tankLoadout = value.trim();
                break;
            case "weaponRange":
                weaponRange = number(value, weaponRange);
                break;
            case "brews":
                brews = number(value, brews);
                break;
            case "restores":
                restores = number(value, restores);
                break;
            case "bastions":
                bastions = number(value, bastions);
                break;
            case "rangingPotions":
                rangingPotions = number(value, rangingPotions);
                break;
            case "staminas":
                staminas = number(value, staminas);
                break;
            case "extendedStaminas":
                extendedStaminas = number(value, extendedStaminas);
                break;
            case "extraItems":
                extraItems = value.trim();
                break;
            case "inventoryPreset":
                try {
                    inventoryPreset = InventoryPreset.valueOf(value.trim());
                } catch (IllegalArgumentException ignored) {
                    // keep the current preset
                }
                break;
            case "blowpipe":
                blowpipe = Boolean.parseBoolean(value.trim());
                break;
            case "runePouch":
                runePouch = Boolean.parseBoolean(value.trim());
                break;
            case "extraBolts":
                try {
                    extraBolts = BoltChoice.valueOf(value.trim());
                } catch (IllegalArgumentException ignored) {
                    // keep the current choice
                }
                break;
            case "extraBoltAmount":
                extraBoltAmount = number(value, extraBoltAmount);
                break;
            case "bloodRunes":
                bloodRunes = Boolean.parseBoolean(value.trim());
                break;
            case "bloodRuneAmount":
                bloodRuneAmount = number(value, bloodRuneAmount);
                break;
            case "brewAtHp":
                brewAtHp = number(value, brewAtHp);
                break;
            case "bastionReserve":
                bastionReserve = number(value, bastionReserve);
                break;
            case "boostDosesForZuk":
                boostDosesForZuk = number(value, boostDosesForZuk);
                break;
            case "staminaReserve":
                staminaReserve = number(value, staminaReserve);
                break;
            case "bloodHeal":
                bloodHeal = Boolean.parseBoolean(value.trim());
                break;
            case "alwaysOffensive":
                alwaysOffensive = Boolean.parseBoolean(value.trim());
                break;
            case "blowpipeSpec":
                blowpipeSpec = Boolean.parseBoolean(value.trim());
                break;
            case "blowpipeSpecMissingHp":
                blowpipeSpecMissingHp = number(value, blowpipeSpecMissingHp);
                break;
            case "sparkEvasion":
                sparkEvasion = Boolean.parseBoolean(value.trim());
                break;
            case "offTick":
                offTick = Boolean.parseBoolean(value.trim());
                break;
            case "leaveShield":
                leaveShield = Boolean.parseBoolean(value.trim());
                break;
            case "leaveMager":
                leaveMager = Boolean.parseBoolean(value.trim());
                break;
            case "zukHealerTiming":
                zukHealerTiming = Boolean.parseBoolean(value.trim());
                break;
            case "zukPullMayCostShield":
                zukPullMayCostShield = Boolean.parseBoolean(value.trim());
                break;
            case "restoreMagic":
                restoreMagic = Boolean.parseBoolean(value.trim());
                break;
            case "tileMarkers":
                tileMarkers = Boolean.parseBoolean(value.trim());
                break;
            case "tickTrace":
                tickTrace = Boolean.parseBoolean(value.trim());
                break;
            case "debugIds":
                debugIds = Boolean.parseBoolean(value.trim());
                break;
            default:
                break;
        }
    }

    public void load() throws IOException {
        Path file = file();
        if (!Files.exists(file)) {
            return;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        }
        for (Option o : OPTIONS) {
            set(o.key, p.getProperty(o.key));
        }
        if (inventoryPreset == InventoryPreset.SAFE && p.getProperty("blowpipe") == null) {
            // Saved by build 23-r7, where the preset itself stood for its items.
            for (Map.Entry<String, String> e : presetValues(InventoryPreset.SAFE).entrySet()) {
                set(e.getKey(), e.getValue());
            }
        }
    }

    /**
     * The settings a preset sets, as key and value text. Choosing a preset in the settings window writes
     * these into the controls shown there; from then on the controls are what is used and saved.
     */
    public static Map<String, String> presetValues(InventoryPreset preset) {
        Map<String, String> values = new LinkedHashMap<>();
        boolean safe = preset == InventoryPreset.SAFE;
        values.put("blowpipe", String.valueOf(safe));
        values.put("runePouch", String.valueOf(safe));
        values.put("bloodRunes", String.valueOf(safe));
        if (safe) {
            values.put("bloodRuneAmount", "500");
            values.put("bloodHeal", "true");
            values.put("alwaysOffensive", "true");
        }
        return values;
    }

    public void save() throws IOException {
        Path file = file();
        Files.createDirectories(file.getParent());
        Properties p = new Properties();
        for (Option o : OPTIONS) {
            p.setProperty(o.key, get(o.key));
        }
        try (OutputStream os = Files.newOutputStream(file)) {
            p.store(os, "Bob Inferno (Reverie) settings");
        }
    }

    /** Prayer only mode hides everything it does not use. */
    public boolean shown(String key) {
        if (mode == InfernoMode.PRAYER_ONLY) {
            switch (key) {
                case "mode":
                case "prayerMode":
                case "tileMarkers":
                case "debugIds":
                case "tickTrace":
                case "rangedLoadout":
                case "mageLoadout":
                case "tankLoadout":
                case "weaponRange":
                    return true;
                default:
                    return false;
            }
        }
        return true;
    }

    public boolean prayerOnly() {
        return mode == InfernoMode.PRAYER_ONLY;
    }

    public PrayerMode prayerMode() {
        return prayerMode;
    }

    public boolean stopOnCape() {
        return stopOnCape;
    }

    public boolean stopOnDeath() {
        return stopOnDeath;
    }

    public boolean sacrificeCape() {
        return sacrificeCape;
    }

    public String rangedLoadout() {
        return rangedLoadout;
    }

    public String mageLoadout() {
        return mageLoadout;
    }

    public String tankLoadout() {
        return tankLoadout;
    }

    public int weaponRange() {
        return weaponRange <= 0 ? 7 : weaponRange;
    }

    public int brews() {
        return Math.max(0, brews);
    }

    public int restores() {
        return Math.max(0, restores);
    }

    public int bastions() {
        return Math.max(0, bastions);
    }

    public int rangingPotions() {
        return Math.max(0, rangingPotions);
    }

    public int staminas() {
        return Math.max(0, staminas);
    }

    public int extendedStaminas() {
        return Math.max(0, extendedStaminas);
    }

    /**
     * Parsed "id:amount" entries; an entry may end in ":s" to force it stackable. Entries that do not
     * parse are ignored, and an id listed twice keeps its first entry.
     */
    public List<ExtraItem> extraItems() {
        List<ExtraItem> out = new ArrayList<>();
        if (extraItems == null) {
            return out;
        }
        for (String part : extraItems.split(",")) {
            String[] fields = part.trim().split(":");
            try {
                int id = Integer.parseInt(fields[0].trim());
                int amount = fields.length > 1 ? Integer.parseInt(fields[1].trim()) : 1;
                boolean stackable = fields.length > 2 && fields[2].trim().equalsIgnoreCase("s");
                boolean seen = false;
                for (ExtraItem e : out) {
                    seen = seen || e.id() == id;
                }
                if (id > 0 && amount > 0 && !seen) {
                    out.add(new ExtraItem(id, amount, stackable));
                }
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
        return out;
    }

    public InventoryPreset inventoryPreset() {
        return inventoryPreset;
    }

    public boolean blowpipe() {
        return blowpipe;
    }

    public boolean runePouch() {
        return runePouch;
    }

    public BoltChoice extraBolts() {
        return extraBolts;
    }

    public int extraBoltAmount() {
        return Math.max(0, extraBoltAmount);
    }

    public boolean bloodRunes() {
        return bloodRunes;
    }

    public int bloodRuneAmount() {
        return Math.max(0, bloodRuneAmount);
    }

    /** A copy with the same values, for trying edits out without touching this one. */
    public InfernoConfig copy() {
        InfernoConfig c = new InfernoConfig();
        for (Option o : OPTIONS) {
            c.set(o.key, get(o.key));
        }
        return c;
    }

    /** Null = let the solver decide from the build. */
    public Integer brewAtHp() {
        return brewAtHp > 0 ? brewAtHp : null;
    }

    public int bastionReserve() {
        return Math.max(0, bastionReserve);
    }

    public int staminaReserve() {
        return Math.max(0, staminaReserve);
    }

    public int boostDosesForZuk() {
        return Math.max(0, boostDosesForZuk);
    }

    public boolean bloodHeal() {
        return bloodHeal;
    }

    public boolean alwaysOffensive() {
        return alwaysOffensive;
    }

    public boolean blowpipeSpec() {
        return blowpipeSpec;
    }

    /** Hitpoints that must be missing before the blowpipe special is spent on healing. */
    public int blowpipeSpecMissingHp() {
        return blowpipeSpecMissingHp > 0 ? blowpipeSpecMissingHp : 20;
    }

    public boolean sparkEvasion() {
        return sparkEvasion;
    }

    public boolean offTick() {
        return offTick;
    }

    public boolean leaveShield() {
        return leaveShield;
    }

    public boolean leaveMager() {
        return leaveMager;
    }

    public boolean zukHealerTiming() {
        return zukHealerTiming;
    }

    public boolean zukPullMayCostShield() {
        return zukPullMayCostShield;
    }

    public boolean restoreMagic() {
        return restoreMagic;
    }

    public boolean tileMarkers() {
        return tileMarkers;
    }

    public boolean tickTrace() {
        return tickTrace;
    }

    public boolean debugIds() {
        return debugIds;
    }
}
